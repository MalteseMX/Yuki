package app.maltese.yuki.memory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PinyinAliasGeneratorTest {

    @Test
    void generatesToneFreePinyinAndInitialsForChineseNames() {
        List<String> shanghai = PinyinAliasGenerator.generateSearchAliases("上海", List.of("Shanghai", "SH"));
        assertThat(shanghai).contains("上海", "shanghai", "shang hai", "sh");

        List<String> person = PinyinAliasGenerator.generateSearchAliases("王明", List.of());
        assertThat(person).contains("王明", "wangming", "wang ming", "wm");

        List<String> ascii = PinyinAliasGenerator.generateSearchAliases("  Yuki Backend ", List.of("yuki-api"));
        assertThat(ascii).containsExactly("yuki backend", "yuki-api");
    }
}
