package com.cabinet.assistant.kb;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import com.cabinet.assistant.AssistantProperties;

/**
 * Reads the guide pages (Markdown with a front matter block) and cuts each page into sections on its "## " headings.
 * The text before the first "## " becomes an "Overview" section when it says more than the page title.
 */
@Component
public class KnowledgeBaseLoader {

    private static final Pattern FRONT_MATTER = Pattern.compile("\\A---\\R(.*?)\\R---\\R", Pattern.DOTALL);
    private static final Set<String> ROLES = Set.of("visitor", "patient", "doctor", "secretary", "admin");

    private final AssistantProperties props;

    public KnowledgeBaseLoader(AssistantProperties props) {
        this.props = props;
    }

    public List<KnowledgeChunk> load() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(props.knowledgeBase());
            Arrays.sort(resources, Comparator.comparing(r -> String.valueOf(r.getFilename())));
            List<KnowledgeChunk> chunks = new ArrayList<>();
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    chunks.addAll(parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), resource.getFilename()));
                }
            }
            if (chunks.isEmpty()) {
                throw new IllegalStateException("No guide page found at " + props.knowledgeBase());
            }
            return chunks;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the guide pages at " + props.knowledgeBase(), e);
        }
    }

    /** Package-private for tests. */
    static List<KnowledgeChunk> parse(String markdown, String fileName) {
        String text = markdown.replace("\r\n", "\n");
        Matcher m = FRONT_MATTER.matcher(text);
        if (!m.find()) {
            throw new IllegalStateException(fileName + ": missing front matter");
        }
        Map<String, String> meta = frontMatter(m.group(1));
        String id = required(meta, "id", fileName);
        String title = required(meta, "title", fileName);
        Set<String> audience = list(required(meta, "audience", fileName));
        if (audience.isEmpty() || !ROLES.containsAll(audience)) {
            throw new IllegalStateException(fileName + ": invalid audience " + audience);
        }
        String module = meta.getOrDefault("module", "");
        String status = meta.getOrDefault("status", "planned");

        List<KnowledgeChunk> chunks = new ArrayList<>();
        String heading = "Overview";
        StringBuilder section = new StringBuilder();
        for (String line : text.substring(m.end()).split("\n")) {
            if (line.startsWith("## ")) {
                add(chunks, id, title, module, audience, status, heading, section);
                heading = line.substring(3).strip();
                section.setLength(0);
            } else if (!line.startsWith("# ")) { // the page title is already in every chunk
                section.append(line).append('\n');
            }
        }
        add(chunks, id, title, module, audience, status, heading, section);
        return chunks;
    }

    private static void add(List<KnowledgeChunk> chunks, String id, String title, String module, Set<String> audience,
                            String status, String heading, StringBuilder section) {
        String body = section.toString().strip();
        if (body.length() >= 40) { // skip empty or one-line sections such as a lone title
            chunks.add(new KnowledgeChunk(id, title, module, audience, status, heading, body));
        }
    }

    private static Map<String, String> frontMatter(String block) {
        Map<String, String> meta = new LinkedHashMap<>();
        for (String line : block.split("\\R")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                meta.put(line.substring(0, colon).strip(), line.substring(colon + 1).strip());
            }
        }
        return meta;
    }

    private static Set<String> list(String value) {
        String inner = value.strip();
        if (inner.startsWith("[") && inner.endsWith("]")) {
            inner = inner.substring(1, inner.length() - 1);
        }
        Set<String> items = new LinkedHashSet<>();
        for (String item : inner.split(",")) {
            if (!item.isBlank()) {
                items.add(item.strip());
            }
        }
        return items;
    }

    private static String required(Map<String, String> meta, String key, String fileName) {
        String value = meta.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(fileName + ": missing '" + key + "' in front matter");
        }
        return value;
    }
}
