package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.audit.RiskPolicy;
import app.maltese.yuki.domain.audit.RiskPolicyRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.RiskPoliciesRecord;
import org.jooq.DSLContext;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.RiskPolicies.RISK_POLICIES;

public final class JooqRiskPolicyRepository implements RiskPolicyRepository {

    private final DSLContext dsl;

    public JooqRiskPolicyRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<RiskPolicy> findActive() {
        return dsl.selectFrom(RISK_POLICIES)
                .where(RISK_POLICIES.ACTIVE.isTrue())
                .orderBy(RISK_POLICIES.VERSION.desc())
                .limit(1)
                .fetchOptional(JooqRiskPolicyRepository::map);
    }

    @Override
    public List<RiskPolicy> listRecent(int limit) {
        int bounded = Math.max(1, Math.min(100, limit));
        return dsl.selectFrom(RISK_POLICIES)
                .orderBy(RISK_POLICIES.VERSION.desc())
                .limit(bounded)
                .fetch(JooqRiskPolicyRepository::map);
    }

    @Override
    public RiskPolicy publish(String specJson, String note, UUID createdBy) {
        String normalizedSpec = (specJson == null || specJson.isBlank()) ? "{\"rules\":[]}" : specJson;
        String safeNote = note == null ? "" : note;
        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            tx.update(RISK_POLICIES)
                    .set(RISK_POLICIES.ACTIVE, false)
                    .where(RISK_POLICIES.ACTIVE.isTrue())
                    .execute();
            RiskPoliciesRecord rec = tx.insertInto(RISK_POLICIES)
                    .set(RISK_POLICIES.ACTIVE, true)
                    .set(RISK_POLICIES.SPEC_JSON, JooqSupport.toJsonb(normalizedSpec, "{\"rules\":[]}"))
                    .set(RISK_POLICIES.NOTE, safeNote)
                    .set(RISK_POLICIES.CREATED_BY, createdBy)
                    .returning()
                    .fetchSingle();
            return map(rec);
        });
    }

    private static RiskPolicy map(RiskPoliciesRecord r) {
        return new RiskPolicy(
                r.getVersion(),
                Boolean.TRUE.equals(r.getActive()),
                r.getSpecJson() == null ? "{\"rules\":[]}" : r.getSpecJson().data(),
                r.getNote(),
                r.getCreatedBy(),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
