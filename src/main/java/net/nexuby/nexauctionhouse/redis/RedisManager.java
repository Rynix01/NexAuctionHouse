package net.nexuby.nexauctionhouse.redis;

import net.nexuby.nexauctionhouse.util.Tasks;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.config.ConfigManager;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.JedisPubSub;
import redis.clients.jedis.params.SetParams;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.logging.Level;

public class RedisManager {

    private final NexAuctionHouse plugin;
    private JedisPool pool;
    private final Map<String, SubscriptionThread> activeSubscriptions = new ConcurrentHashMap<>();
    private final Map<String, String> ownedLocks = new ConcurrentHashMap<>();
    private String channelPrefix;
    private SignedMessageCodec messageCodec;

    public RedisManager(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    public boolean connect() {
        ConfigManager config = plugin.getConfigManager();
        this.channelPrefix = config.getRedisChannelPrefix();

        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(config.getRedisMaxPoolSize());
        poolConfig.setMaxIdle(config.getRedisMaxPoolSize());
        poolConfig.setMinIdle(1);
        poolConfig.setTestOnBorrow(true);
        poolConfig.setTestWhileIdle(true);

        String host = config.getRedisHost();
        int port = config.getRedisPort();
        int timeout = config.getRedisTimeout();
        String password = config.getRedisPassword();
        int database = config.getRedisDatabase();
        String secret = config.getRedisMessageSecret();
        if (secret == null || secret.length() < 32) {
            plugin.getLogger().severe("Cross-server Redis message-secret must contain at least 32 characters.");
            return false;
        }
        this.messageCodec = new SignedMessageCodec(secret);

        try {
            DefaultJedisClientConfig.Builder clientConfig = DefaultJedisClientConfig.builder()
                    .connectionTimeoutMillis(timeout)
                    .socketTimeoutMillis(timeout)
                    .database(database)
                    .ssl(config.getRedisSSL());
            if (password != null && !password.isEmpty()) clientConfig.password(password);
            this.pool = new JedisPool(poolConfig, new HostAndPort(host, port), clientConfig.build());

            // Test the connection
            try (Jedis jedis = pool.getResource()) {
                jedis.ping();
            }

            plugin.getLogger().info("Redis connection established. (" + host + ":" + port + ")");
            return true;
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to connect to Redis at " + host + ":" + port, e);
            return false;
        }
    }

    /**
     * Publishes a message to a Redis channel (prefixed).
     */
    public void publish(String channel, String message) {
        String fullChannel = channelPrefix + ":" + channel;
        Tasks.async(plugin, () -> {
            try (Jedis jedis = pool.getResource()) {
                jedis.publish(fullChannel, messageCodec.sign(message));
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Failed to publish to Redis channel: " + fullChannel, e);
            }
        });
    }

    /**
     * Subscribes to a Redis channel (prefixed) with the given message handler.
     * The handler receives (channel, message) on a dedicated thread. The other one runs when
     * the connection was lost and is back; messages from in between are gone.
     */
    public void subscribe(String channel, BiConsumer<String, String> handler, Runnable reconnected) {
        String fullChannel = channelPrefix + ":" + channel;

        JedisPubSub pubSub = new JedisPubSub() {
            private boolean connectedBefore;

            @Override
            public void onSubscribe(String ch, int subscribedChannels) {
                if (connectedBefore) {
                    plugin.getLogger().info("Redis is back for " + ch + ".");
                    reconnected.run();
                }
                connectedBefore = true;
            }

            @Override
            public void onMessage(String ch, String message) {
                try {
                    String verified = messageCodec.verify(message);
                    if (verified != null) {
                        handler.accept(ch, verified);
                    } else {
                        plugin.getLogger().warning("Rejected invalid or replayed Redis message on " + ch);
                    }
                } catch (Exception e) {
                    plugin.getLogger().log(Level.WARNING, "Error processing Redis message on " + ch, e);
                }
            }
        };

        SubscriptionThread thread = new SubscriptionThread(fullChannel, pubSub);
        thread.setDaemon(true);
        thread.setName("NexAH-Redis-Sub-" + channel);
        thread.start();

        activeSubscriptions.put(channel, thread);
    }

    /**
     * Attempts to acquire a distributed lock using Redis SET NX with expiration.
     * Returns true if the lock was acquired.
     */
    public boolean tryLock(String key, int ttlSeconds) {
        String fullKey = channelPrefix + ":lock:" + key;
        String token = plugin.getConfigManager().getServerId() + ":" + UUID.randomUUID();
        try (Jedis jedis = pool.getResource()) {
            String result = jedis.set(fullKey, token, SetParams.setParams().nx().ex(ttlSeconds));
            if (!"OK".equals(result)) return false;
            ownedLocks.put(fullKey, token);
            return true;
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to acquire Redis lock: " + fullKey, e);
            return false;
        }
    }

    /**
     * Releases a distributed lock.
     */
    public void releaseLock(String key) {
        String fullKey = channelPrefix + ":lock:" + key;
        String token = ownedLocks.remove(fullKey);
        if (token == null) return;
        try (Jedis jedis = pool.getResource()) {
            jedis.eval(
                    "if redis.call('get', KEYS[1]) == ARGV[1] then "
                            + "return redis.call('del', KEYS[1]) else return 0 end",
                    List.of(fullKey), List.of(token));
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Failed to release Redis lock: " + fullKey, e);
        }
    }

    public boolean isConnected() {
        if (pool == null || pool.isClosed()) return false;
        try (Jedis jedis = pool.getResource()) {
            return "PONG".equals(jedis.ping());
        } catch (Exception e) {
            return false;
        }
    }

    public void disconnect() {
        // Unsubscribe and stop all subscription threads
        for (Map.Entry<String, SubscriptionThread> entry : activeSubscriptions.entrySet()) {
            entry.getValue().shutdown();
        }
        activeSubscriptions.clear();
        ownedLocks.clear();

        if (pool != null && !pool.isClosed()) {
            pool.close();
            plugin.getLogger().info("Redis connection closed.");
        }
    }

    /**
     * Dedicated thread for a Redis subscription. Handles reconnection on failure.
     */
    private class SubscriptionThread extends Thread {
        private final String channel;
        private final JedisPubSub pubSub;
        private volatile boolean running = true;

        SubscriptionThread(String channel, JedisPubSub pubSub) {
            this.channel = channel;
            this.pubSub = pubSub;
        }

        @Override
        public void run() {
            while (running && !Thread.currentThread().isInterrupted()) {
                try (Jedis jedis = pool.getResource()) {
                    jedis.subscribe(pubSub, channel);
                } catch (Exception e) {
                    if (running) {
                        plugin.getLogger().log(Level.WARNING, "Redis subscription lost for " + channel + ", reconnecting in 5s...", e);
                        try {
                            Thread.sleep(5000);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
        }

        void shutdown() {
            running = false;
            try {
                pubSub.unsubscribe();
            } catch (Exception ignored) {
            }
            this.interrupt();
        }
    }
}
