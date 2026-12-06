package app.maltese.yuki.worker.config;

import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.persistence.JooqCreditRepository;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class WorkerCoreConfig {

    @Bean
    public Clock workerClock() {
        return Clock.systemUTC();
    }

    @Bean
    public CreditRepository creditRepository(DSLContext dsl) {
        return new JooqCreditRepository(dsl);
    }
}
