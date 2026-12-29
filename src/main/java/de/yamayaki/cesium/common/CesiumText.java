package de.yamayaki.cesium.common;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds the mod's user-facing text.
 * <p>
 * Every string is resolved in Java against the language files inside the mod jar
 * ({@code /assets/cesium/lang/<lang>.json}) rather than relying on Minecraft's {@code Language} registry.
 * Why: Cesium depends only on Fabric Loader and Minecraft, and a player who installs Cesium into
 * {@code mods/} WITHOUT Fabric API has no resource-pack module to mount mod {@code assets/} into the
 * vanilla {@code vanilla}-only resource manager. In that setup {@code Language.getInstance()} never sees
 * {@code assets/cesium/lang/en_us.json}, so a translatable component silently falls back to its Chinese
 * literal even when the game language is English (observed on the real client in R49).
 * <p>
 * Loading the JSON directly from the mod's own jar works on BOTH dedicated servers and clients, with or
 * without Fabric API, and never shows an untranslated key. Language selection follows the client
 * language setting when available; headless/server contexts default to Chinese ({@code zh_cn}).
 */
public final class CesiumText {
    private static final String DEFAULT_LANG = "zh_cn";
    private static final Map<String, Map<String, String>> CACHE = new ConcurrentHashMap<>();
    private static volatile Method selectedLanguageMethod;
    private static volatile boolean selectedLanguageMethodLookedUp = false;

    private CesiumText() {
    }

    public static Component of(final String key, final String chineseFallback) {
        return of(key, chineseFallback, new Object[0]);
    }

    public static Component of(final String key, final String chineseFallback, final Object... args) {
        final String lang = currentLanguageCode();
        final String template = lookup(lang, key, chineseFallback);

        return Component.literal(format(template, args));
    }

    /** Resolves the template from the bundled language JSON, falling back to zh_cn then the caller's Chinese literal. */
    static String lookup(final String lang, final String key, final String chineseFallback) {
        final Map<String, String> table = loadTable(lang);
        String value = table == null ? null : table.get(key);

        if (value == null && !DEFAULT_LANG.equals(lang)) {
            final Map<String, String> zh = loadTable(DEFAULT_LANG);
            value = zh == null ? null : zh.get(key);
        }

        return value != null ? value : chineseFallback;
    }

    private static Map<String, String> loadTable(final String lang) {
        return CACHE.computeIfAbsent(lang, code -> {
            final String path = "/assets/cesium/lang/" + code + ".json";

            try (final InputStream in = CesiumText.class.getResourceAsStream(path)) {
                if (in == null) {
                    return Map.of();
                }

                final JsonObject obj = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                final Map<String, String> result = new ConcurrentHashMap<>();

                for (final Map.Entry<String, com.google.gson.JsonElement> entry : obj.entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) {
                        result.put(entry.getKey(), entry.getValue().getAsString());
                    }
                }

                return result;
            } catch (final Throwable unreadable) {
                return Map.of();
            }
        });
    }

    /**
     * Sequential {@code %s} substitution (never {@code String.format}, so a literal {@code %} in a translated
     * string can never throw). Missing arguments leave the placeholder intact; extra arguments are ignored.
     */
    static String format(final String template, final Object[] args) {
        if (args == null || args.length == 0 || template.indexOf("%s") < 0) {
            return template;
        }

        final StringBuilder out = new StringBuilder(template.length() + 32);
        int from = 0;
        int index = 0;

        while (index < args.length) {
            final int pos = template.indexOf("%s", from);

            if (pos < 0) {
                break;
            }

            out.append(template, from, pos).append(renderArg(args[index]));
            from = pos + 2;
            index++;
        }

        out.append(template.substring(from));
        return out.toString();
    }

    /** Nested {@link Component} arguments must contribute their plain text, not {@code literal{...}}'s toString. */
    private static String renderArg(final Object arg) {
        return arg instanceof Component component ? component.getString() : String.valueOf(arg);
    }

    /**
     * The active language code ({@code en_us}, {@code zh_cn}, ...). Uses reflection for the client-only
     * {@code LanguageManager} lookup so loading {@code CesiumText} on a dedicated server never links any
     * client-only class; falls back to Chinese when the selected language is not bundled or undecidable.
     */
    static String currentLanguageCode() {
        try {
            final Method getter = selectedLanguageMethod();

            if (getter != null) {
                final Object client = Class.forName("net.minecraft.client.Minecraft")
                        .getMethod("getInstance").invoke(null);

                if (client != null) {
                    final Object manager = client.getClass().getMethod("getLanguageManager").invoke(client);

                    if (manager != null) {
                        final Object code = getter.invoke(manager);

                        if (code instanceof String selected && !selected.isBlank()) {
                            if ("en_us".equals(selected)) {
                                return "en_us";
                            }

                            // Only bundled languages can be loaded; every other UI language falls back to
                            // Chinese (the port's primary language) rather than showing raw translation keys.
                            return loadTable(selected).isEmpty() ? DEFAULT_LANG : selected;
                        }
                    }
                }
            }
        } catch (final Throwable undecidable) {
            // Headless tests, dedicated server, or early startup before LanguageManager exists.
        }

        return DEFAULT_LANG;
    }

    private static Method selectedLanguageMethod() {
        if (!selectedLanguageMethodLookedUp) {
            synchronized (CesiumText.class) {
                if (!selectedLanguageMethodLookedUp) {
                    try {
                        selectedLanguageMethod = Class.forName("net.minecraft.client.resources.language.LanguageManager")
                                .getMethod("getSelected");
                    } catch (final Throwable unavailable) {
                        selectedLanguageMethod = null;
                    }

                    selectedLanguageMethodLookedUp = true;
                }
            }
        }

        return selectedLanguageMethod;
    }
}
