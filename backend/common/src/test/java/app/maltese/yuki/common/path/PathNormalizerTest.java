package app.maltese.yuki.common.path;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PathNormalizerTest {

    @Test
    void normalizesRootAndRelativePathsAndExtractsParentAndFileName() {
        assertThat(PathNormalizer.normalizeAllowRoot("")).isEmpty();
        assertThat(PathNormalizer.normalizeAllowRoot("/")).isEmpty();
        assertThat(PathNormalizer.normalizeNonRoot("/research-notes/weekly-plan.md/"))
                .isEqualTo("research-notes/weekly-plan.md");
        assertThat(PathNormalizer.parentPath("research-notes/weekly-plan.md"))
                .isEqualTo("research-notes");
        assertThat(PathNormalizer.parentPath("AGENTS.md")).isEmpty();
        assertThat(PathNormalizer.fileName("research-notes/weekly-plan.md"))
                .isEqualTo("weekly-plan.md");
    }

    @Test
    void rejectsTraversalBackslashesAndEmptySegments() {
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("/")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("../etc/passwd")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("a/../b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("a\\b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PathNormalizer.normalizeNonRoot("a//b")).isInstanceOf(IllegalArgumentException.class);
    }
}
