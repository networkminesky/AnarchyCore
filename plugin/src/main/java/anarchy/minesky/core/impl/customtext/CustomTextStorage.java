package anarchy.minesky.core.impl.customtext;

import org.bukkit.plugin.Plugin;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Carrega mensagens do {@code custom.txt} no estilo Essentials CustomText.
 */
public final class CustomTextStorage {

    private static final Pattern HEADER = Pattern.compile("^([a-zA-Z0-9_-]+):(.*)$");

    private final Plugin plugin;
    private final File file;
    private final Map<String, List<String>> entries = new LinkedHashMap<>();

    public CustomTextStorage(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "custom.txt");
    }

    public void load() {
        entries.clear();
        ensureFile();
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            parse(reader.lines().toList());
        } catch (IOException error) {
            plugin.getLogger().warning("[CustomText] Falha ao ler custom.txt: " + error.getMessage());
        }
    }

    public List<String> ids() {
        return new ArrayList<>(entries.keySet());
    }

    public List<String> lines(String id) {
        if (id == null) {
            return List.of();
        }
        List<String> lines = entries.get(id.toLowerCase(Locale.ROOT));
        return lines == null ? List.of() : List.copyOf(lines);
    }

    public boolean exists(String id) {
        return id != null && entries.containsKey(id.toLowerCase(Locale.ROOT));
    }

    private void ensureFile() {
        if (file.exists()) {
            return;
        }
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
            plugin.getLogger().warning("[CustomText] Não foi possível criar a pasta de dados.");
            return;
        }
        try (var stream = plugin.getResource("custom.txt")) {
            if (stream != null) {
                plugin.saveResource("custom.txt", false);
            } else {
                Files.writeString(file.toPath(), defaultContent(), StandardCharsets.UTF_8);
            }
        } catch (IOException error) {
            plugin.getLogger().warning("[CustomText] Falha ao criar custom.txt: " + error.getMessage());
        }
    }

    private void parse(List<String> rawLines) {
        String currentId = null;
        List<String> currentLines = null;

        for (String rawLine : rawLines) {
            String line = rawLine == null ? "" : rawLine;
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                continue;
            }

            Matcher header = HEADER.matcher(line);
            if (header.matches()) {
                flush(currentId, currentLines);
                currentId = header.group(1).toLowerCase(Locale.ROOT);
                currentLines = new ArrayList<>();
                String inline = header.group(2);
                if (inline != null && !inline.isBlank()) {
                    currentLines.add(inline.stripLeading());
                }
                continue;
            }

            if (currentId != null) {
                currentLines.add(line);
            }
        }
        flush(currentId, currentLines);
    }

    private void flush(String id, List<String> lines) {
        if (id == null || lines == null || lines.isEmpty()) {
            return;
        }
        entries.put(id, Collections.unmodifiableList(new ArrayList<>(lines)));
    }

    private static String defaultContent() {
        return """
                # CustomText — mensagens editáveis (/customtext <nome>)
                # Use & para cores. URLs ficam clicáveis automaticamente.

                site:
                &fAcesse o site do servidor: &bhttps://minesky.com.br

                regras:
                &6Regras do servidor
                &7Edite este texto em plugins/AnarchyCore/custom.txt
                """;
    }
}