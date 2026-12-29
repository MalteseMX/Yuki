package app.maltese.yuki.runtime.config;

import app.maltese.yuki.agent.context.ContextItemCodec;
import app.maltese.yuki.common.crypto.CredentialCipher;
import app.maltese.yuki.common.redis.RedisKeys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@AutoConfiguration(afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration")
@EnableConfigurationProperties({
        YukiSecurityProperties.class,
        YukiClickHouseProperties.class,
        YukiTavilyProperties.class
})
public class YukiCoreAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public YukiProductionSecurityValidator productionSecurityValidator(Environment environment) {
        YukiProductionSecurityValidator validator = new YukiProductionSecurityValidator();
        validator.validate(environment);
        return validator;
    }

    @Bean
    @ConditionalOnMissingBean
    public Clock systemClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public RedisKeys redisKeys(@Value("${yuki.env:development}") String env) {
        return RedisKeys.of(env);
    }

    @Bean
    @ConditionalOnMissingBean
    public CredentialCipher credentialCipher(YukiSecurityProperties security) {
        return CredentialCipher.fromBase64(security.getCredentialKey(), security.getKeyVersion());
    }

    @Bean
    @ConditionalOnMissingBean
    public ContextItemCodec contextItemCodec(ObjectMapper mapper) {
        return new ContextItemCodec(mapper);
    }
}
