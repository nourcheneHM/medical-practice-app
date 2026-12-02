package com.cabinet.assistant.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.assistant.AssistantProperties;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** The guide pages of the help assistant are valid and only use screen names that exist (G-33). */
class GuidePagesTest {

    private static final AssistantProperties PROPS = new AssistantProperties(true, "http://localhost:11434", "m", "e",
            "classpath*:assistant/kb/**/*.md", 8, 4, 0.5, true, Duration.ofSeconds(5));

    @Test
    void everyPageParsesWithAudienceAndSections() {
        List<KnowledgeChunk> chunks = new KnowledgeBaseLoader(PROPS).load();
        assertThat(chunks).isNotEmpty();
        assertThat(chunks.stream().map(KnowledgeChunk::docId).distinct().count()).isGreaterThanOrEqualTo(15);
        Set<String> roles = Set.of("visitor", "patient", "doctor", "secretary", "admin");
        assertThat(chunks).allSatisfy(c -> assertThat(roles).containsAll(c.audience()));
        // Every role has guide pages.
        for (String role : roles) {
            assertThat(chunks).anySatisfy(c -> assertThat(c.visibleTo(role)).isTrue());
        }
        // Staff-only pages are never visible to patients or visitors.
        assertThat(chunks.stream().filter(c -> c.docId().startsWith("admin.")).allMatch(c -> !c.visibleTo("patient") && !c.visibleTo("visitor"))).isTrue();
    }

    @Test
    void everyScreenNameOfTheGuideExistsInTheLabels() throws Exception {
        Properties labels = new Properties();
        try (var in = new ClassPathResource("assistant/ui-labels_en.properties").getInputStream()) {
            labels.load(in);
        }
        Pattern placeholder = Pattern.compile("\\{\\{([a-zA-Z0-9_.]+)}}");
        for (KnowledgeChunk c : new KnowledgeBaseLoader(PROPS).load()) {
            Matcher m = placeholder.matcher(c.text());
            while (m.find()) {
                assertThat(labels).as("%s uses {{%s}}", c.docId(), m.group(1)).containsKey(m.group(1));
            }
        }
    }

    @Test
    void aPageWithoutFrontMatterIsRefused() {
        assertThatThrownBy(() -> KnowledgeBaseLoader.parse("# Title\nno front matter", "x.md")).hasMessageContaining("front matter");
    }
}
