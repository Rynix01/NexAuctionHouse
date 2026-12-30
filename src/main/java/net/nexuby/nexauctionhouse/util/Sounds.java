package net.nexuby.nexauctionhouse.util;

import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Finds a sound by any way of writing its name. */
public final class Sounds {

    private static final Map<String, Optional<Sound>> CACHE = new ConcurrentHashMap<>();

    private Sounds() {
    }

    /**
     * Reads "entity.arrow.hit_player", "minecraft:entity.arrow.hit_player" and the constant
     * name ENTITY_ARROW_HIT_PLAYER. In the constant the dots are underscores too, so it
     * cannot be turned into the key and has to be looked up.
     */
    public static Optional<Sound> find(String name) {
        if (name == null || name.isBlank()) return Optional.empty();
        return CACHE.computeIfAbsent(name.trim().toLowerCase(Locale.ROOT), Sounds::lookUp);
    }

    private static Optional<Sound> lookUp(String name) {
        Sound sound = get(name);
        if (sound != null) return Optional.of(sound);

        // A constant name: every underscore is either one or a dot of the key. Trying the few
        // combinations needs nothing but the registry, which looks the same in every version.
        String[] words = name.split("_");
        if (words.length < 2 || words.length > 11) return Optional.empty();
        for (int dots = 1; dots < 1 << (words.length - 1); dots++) {
            StringBuilder key = new StringBuilder(words[0]);
            for (int i = 1; i < words.length; i++) {
                key.append((dots >> (i - 1) & 1) == 1 ? '.' : '_').append(words[i]);
            }
            sound = get(key.toString());
            if (sound != null) return Optional.of(sound);
        }
        return Optional.empty();
    }

    private static Sound get(String key) {
        NamespacedKey namespaced = NamespacedKey.fromString(key);
        return namespaced == null ? null : Registry.SOUNDS.get(namespaced);
    }
}
