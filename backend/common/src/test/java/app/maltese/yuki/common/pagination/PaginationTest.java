package app.maltese.yuki.common.pagination;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PaginationTest {

    @Test
    void appliesDefaultsAndComputesHasMoreFlag() {
        PageRequest request = PageRequest.of(null, null);
        assertThat(request.limit()).isEqualTo(PageRequest.DEFAULT_LIMIT);
        assertThat(request.offset()).isZero();

        PageResult<String> page = new PageResult<>(List.of("a", "b"), 5, 2, 0);
        assertThat(page.hasMore()).isTrue();
    }
}
