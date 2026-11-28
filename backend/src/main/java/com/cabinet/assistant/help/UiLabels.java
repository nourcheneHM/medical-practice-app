package com.cabinet.assistant.help;

import com.cabinet.assistant.Language;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Screen and menu names of the user interface in each language (assistant/ui-labels_xx.properties). Guide pages write
 * {{menu.book}} instead of a name, so an answer in German uses the German label the user actually sees.
 * Keep these files in step with the frontend translations (frontend/src/i18n).
 */
@Component
public class UiLabels {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-zA-Z0-9_.]+)}}");

    private final Map<Language, Properties> labels = new EnumMap<>(Language.class);

    public UiLabels() {
        for (Language language : Language.values()) {
            labels.put(language, load("assistant/ui-labels_" + language.code() + ".properties"));
        }
    }

    /** Replaces every {{key}} by its label, in bold-free quotes; unknown keys are left readable. */
    public String apply(String text, Language language) {
        Properties p = labels.get(language);
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String key = m.group(1);
            String value = p.getProperty(key, labels.get(Language.EN).getProperty(key, key));
            m.appendReplacement(out, Matcher.quoteReplacement("\"" + value + "\""));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static Properties load(String path) {
        Properties p = new Properties();
        ClassPathResource resource = new ClassPathResource(path);
        if (!resource.exists()) {
            return p;
        }
        try (InputStream in = resource.getInputStream()) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return p;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + path, e);
        }
    }
}
