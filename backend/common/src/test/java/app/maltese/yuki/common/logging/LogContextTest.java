package app.maltese.yuki.common.logging;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LogContextTest {

    @Test
    void restoresPreviousMdcValuesOnClose() {
        MDC.clear();
        MDC.put(LogFields.REQUEST_ID, "outer-req");
        try (LogContext ignored = LogContext.open(Map.of(
                LogFields.REQUEST_ID, "inner-req",
                LogFields.USER_ID, "u-1",
                LogFields.ASSISTANT_ID, "a-1"))) {
            assertThat(MDC.get(LogFields.REQUEST_ID)).isEqualTo("inner-req");
            assertThat(MDC.get(LogFields.USER_ID)).isEqualTo("u-1");
            assertThat(MDC.get(LogFields.ASSISTANT_ID)).isEqualTo("a-1");
        }
        assertThat(MDC.get(LogFields.REQUEST_ID)).isEqualTo("outer-req");
        assertThat(MDC.get(LogFields.USER_ID)).isNull();
        assertThat(MDC.get(LogFields.ASSISTANT_ID)).isNull();
        MDC.clear();
    }
}
