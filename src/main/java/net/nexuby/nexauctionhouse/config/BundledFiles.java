package net.nexuby.nexauctionhouse.config;

import net.nexuby.nexauctionhouse.NexAuctionHouse;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Menus and themes come with the plugin once per language; the server gets the ones of its own. */
public final class BundledFiles {

    /** The folder inside "gui" and "themes" of the jar, English being at the top. */
    private static final List<String> LANGUAGE_FOLDERS = List.of("", "tr/");

    private BundledFiles() {
    }

    /** The bundled file in the configured language, or the English one. */
    public static InputStream open(NexAuctionHouse plugin, String folder, String fileName) {
        InputStream translated = plugin.getResource(
                folder + "/" + plugin.getConfigManager().getDefaultLanguage() + "/" + fileName);
        return translated != null ? translated : plugin.getResource(folder + "/" + fileName);
    }

    /**
     * Creates the file if it is missing. When the language was changed later, a file nobody has
     * edited is exchanged for the one in the new language; an edited file is never touched.
     */
    public static void save(NexAuctionHouse plugin, String folder, String fileName) {
        File file = new File(plugin.getDataFolder(), folder + "/" + fileName);
        try (InputStream stream = open(plugin, folder, fileName)) {
            if (stream == null) return;
            byte[] wanted = stream.readAllBytes();
            if (!file.exists() || isUntouchedTranslation(plugin, folder, fileName, file, wanted)) {
                Files.write(file.toPath(), wanted);
            }
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not create " + folder + "/" + fileName + ": " + exception.getMessage());
        }
    }

    private static boolean isUntouchedTranslation(NexAuctionHouse plugin, String folder, String fileName,
                                                  File file, byte[] wanted) throws IOException {
        String current = text(Files.readAllBytes(file.toPath()));
        if (current.equals(text(wanted))) return false;
        for (String language : LANGUAGE_FOLDERS) {
            try (InputStream stream = plugin.getResource(folder + "/" + language + fileName)) {
                if (stream != null && current.equals(text(stream.readAllBytes()))) return true;
            }
        }
        return false;
    }

    private static String text(byte[] content) {
        return new String(content, StandardCharsets.UTF_8).replace("\r\n", "\n").stripTrailing();
    }
}
