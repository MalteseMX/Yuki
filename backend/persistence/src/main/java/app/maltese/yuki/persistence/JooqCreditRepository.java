package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditAccountFrozenException;
import app.maltese.yuki.domain.billing.CreditAccountStatus;
import app.maltese.yuki.domain.billing.CreditLedgerEntry;
import app.maltese.yuki.domain.billing.CreditLedgerKind;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.billing.CreditReservation;
import app.maltese.yuki.domain.billing.CreditSourceType;
import app.maltese.yuki.domain.billing.InsufficientCreditsException;
import app.maltese.yuki.domain.billing.ReservationStatus;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.RawJson;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.persistence.jooq.tables.records.CreditAccountsRecord;
import app.maltese.yuki.persistence.jooq.tables.records.CreditLedgerRecord;
import app.maltese.yuki.persistence.jooq.tables.records.CreditReservationsRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.CreditAccounts.CREDIT_ACCOUNTS;
import static app.maltese.yuki.persistence.jooq.tables.CreditLedger.CREDIT_LEDGER;
import static app.maltese.yuki.persistence.jooq.tables.CreditReservations.CREDIT_RESERVATIONS;

/**
 * Row-locked PostgreSQL TCC implementation for micro-USD credit accounts and immutable ledger.
 */
public final class JooqCreditRepository implements CreditRepository {

    private final DSLContext dsl;

    public JooqCreditRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public CreditAccount ensureAccount(UUID userId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        dsl.insertInto(CREDIT_ACCOUNTS)
                .set(CREDIT_ACCOUNTS.USER_ID, userId)
                .onConflict(CREDIT_ACCOUNTS.USER_ID)
                .doNothing()
                .execute();
        return findAccount(userId).orElseThrow();
    }

    @Override
    public Optional<CreditAccount> findAccount(UUID userId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        return dsl.selectFrom(CREDIT_ACCOUNTS)
                .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                .fetchOptional(JooqCreditRepository::mapAccount);
    }

    @Override
    public CreditAccount adjust(
            UUID userId,
            UUID assistantId,
            String idempotencyKey,
            CreditLedgerKind kind,
            CreditSourceType sourceType,
            String productKey,
            String reason,
            Money delta,
            String usageLinesJson) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(idempotencyKey, "idempotencyKey");
        DomainPreconditions.requireNonNull(kind, "kind");
        DomainPreconditions.requireNonNull(sourceType, "sourceType");
        DomainPreconditions.requireNonNull(delta, "delta");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            tx.insertInto(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.USER_ID, userId)
                    .onConflict(CREDIT_ACCOUNTS.USER_ID)
                    .doNothing()
                    .execute();

            CreditAccountsRecord account = tx.selectFrom(CREDIT_ACCOUNTS)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                    .forUpdate()
                    .fetchSingle();

            boolean exists = tx.fetchExists(
                    tx.selectOne().from(CREDIT_LEDGER).where(CREDIT_LEDGER.IDEMPOTENCY_KEY.eq(idempotencyKey)));
            if (exists) {
                return mapAccount(account);
            }

            long nextBalance = Math.addExact(account.getBalanceUsdMicros(), delta.micros());
            if (nextBalance < account.getReservedUsdMicros()) {
                throw new IllegalStateException("insufficient available credits for adjustment");
            }

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            CreditAccountsRecord updated = tx.update(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.BALANCE_USD_MICROS, nextBalance)
                    .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                    .returning()
                    .fetchSingle();

            tx.insertInto(CREDIT_LEDGER)
                    .set(CREDIT_LEDGER.USER_ID, userId)
                    .set(CREDIT_LEDGER.ASSISTANT_ID, assistantId)
                    .set(CREDIT_LEDGER.IDEMPOTENCY_KEY, idempotencyKey)
                    .set(CREDIT_LEDGER.KIND, JooqSupport.wire(kind))
                    .set(CREDIT_LEDGER.SOURCE_TYPE, JooqSupport.wire(sourceType))
                    .set(CREDIT_LEDGER.PRODUCT_KEY, productKey == null ? "" : productKey)
                    .set(CREDIT_LEDGER.REASON, reason == null ? "" : reason)
                    .set(CREDIT_LEDGER.BILLABLE, true)
                    .set(CREDIT_LEDGER.DELTA_USD_MICROS, delta.micros())
                    .set(CREDIT_LEDGER.BALANCE_AFTER_USD_MICROS, nextBalance)
                    .set(CREDIT_LEDGER.USAGE_LINES_JSON, JooqSupport.toJsonb(usageLinesJson, "[]"))
                    .set(CREDIT_LEDGER.CREATED_AT, now)
                    .execute();

            return mapAccount(updated);
        });
    }

    @Override
    public CreditReservation reserve(
            UUID userId,
            UUID assistantId,
            String idempotencyKey,
            UUID runId,
            CreditSourceType sourceType,
            Money amount,
            Instant expiresAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(idempotencyKey, "idempotencyKey");
        DomainPreconditions.requireNonNull(sourceType, "sourceType");
        DomainPreconditions.requireNonNull(amount, "amount");
        DomainPreconditions.requirePositive(amount.micros(), "amount");
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            tx.insertInto(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.USER_ID, userId)
                    .onConflict(CREDIT_ACCOUNTS.USER_ID)
                    .doNothing()
                    .execute();

            // Acquire the per-user account row lock before checking idempotencyKey so concurrent
            // retries with the same key serialize cleanly without TOCTOU races or double holds.
            CreditAccountsRecord account = tx.selectFrom(CREDIT_ACCOUNTS)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                    .forUpdate()
                    .fetchSingle();

            Optional<CreditReservationsRecord> existing = tx.selectFrom(CREDIT_RESERVATIONS)
                    .where(CREDIT_RESERVATIONS.IDEMPOTENCY_KEY.eq(idempotencyKey))
                    .fetchOptional();
            if (existing.isPresent()) {
                return mapReservation(existing.get());
            }

            if (CreditAccountStatus.FROZEN.wireValue().equals(account.getStatus())) {
                throw new CreditAccountFrozenException();
            }
            long available = account.getBalanceUsdMicros() - account.getReservedUsdMicros();
            if (available < amount.micros()) {
                throw new InsufficientCreditsException(available, amount.micros());
            }

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            tx.update(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.RESERVED_USD_MICROS, account.getReservedUsdMicros() + amount.micros())
                    .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                    .execute();

            CreditReservationsRecord inserted = tx.insertInto(CREDIT_RESERVATIONS)
                    .set(CREDIT_RESERVATIONS.ID, UuidV7.next())
                    .set(CREDIT_RESERVATIONS.USER_ID, userId)
                    .set(CREDIT_RESERVATIONS.ASSISTANT_ID, assistantId)
                    .set(CREDIT_RESERVATIONS.IDEMPOTENCY_KEY, idempotencyKey)
                    .set(CREDIT_RESERVATIONS.RUN_ID, runId)
                    .set(CREDIT_RESERVATIONS.SOURCE_TYPE, JooqSupport.wire(sourceType))
                    .set(CREDIT_RESERVATIONS.RESERVED_USD_MICROS, amount.micros())
                    .set(CREDIT_RESERVATIONS.STATUS, ReservationStatus.RESERVED.wireValue())
                    .set(CREDIT_RESERVATIONS.EXPIRES_AT, JooqSupport.toOffsetDateTime(expiresAt))
                    .returning()
                    .fetchSingle();
            return mapReservation(inserted);
        });
    }

    @Override
    public CreditReservation settle(
            UUID reservationId,
            String idempotencyKey,
            CreditSourceType sourceType,
            String productKey,
            String reason,
            boolean billable,
            Money actualCost,
            String usageLinesJson) {
        DomainPreconditions.requireNonNull(reservationId, "reservationId");
        DomainPreconditions.requireNonBlank(idempotencyKey, "idempotencyKey");
        DomainPreconditions.requireNonNull(sourceType, "sourceType");
        DomainPreconditions.requireNonNull(actualCost, "actualCost");
        DomainPreconditions.requireNonNegative(actualCost.micros(), "actualCost");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            CreditReservationsRecord res = tx.selectFrom(CREDIT_RESERVATIONS)
                    .where(CREDIT_RESERVATIONS.ID.eq(reservationId))
                    .forUpdate()
                    .fetchOptional()
                    .orElseThrow(() -> new IllegalStateException("reservation not found: " + reservationId));

            if (ReservationStatus.SETTLED.wireValue().equals(res.getStatus())) {
                return mapReservation(res);
            }
            if (!ReservationStatus.RESERVED.wireValue().equals(res.getStatus())) {
                throw new IllegalStateException("cannot settle reservation in status " + res.getStatus());
            }

            CreditAccountsRecord account = tx.selectFrom(CREDIT_ACCOUNTS)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(res.getUserId()))
                    .forUpdate()
                    .fetchSingle();

            long chargeMicros = billable ? actualCost.micros() : 0L;
            long nextReserved = account.getReservedUsdMicros() - res.getReservedUsdMicros();
            long nextBalance = account.getBalanceUsdMicros() - chargeMicros;
            if (nextReserved < 0) {
                throw new IllegalStateException("reserved balance underflow for user " + res.getUserId());
            }
            if (nextBalance < nextReserved) {
                chargeMicros = Math.max(0L, account.getBalanceUsdMicros() - nextReserved);
                nextBalance = account.getBalanceUsdMicros() - chargeMicros;
            }

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            tx.update(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.BALANCE_USD_MICROS, nextBalance)
                    .set(CREDIT_ACCOUNTS.RESERVED_USD_MICROS, nextReserved)
                    .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(res.getUserId()))
                    .execute();

            CreditReservationsRecord settled = tx.update(CREDIT_RESERVATIONS)
                    .set(CREDIT_RESERVATIONS.SETTLED_USD_MICROS, chargeMicros)
                    .set(CREDIT_RESERVATIONS.STATUS, ReservationStatus.SETTLED.wireValue())
                    .set(CREDIT_RESERVATIONS.UPDATED_AT, now)
                    .where(CREDIT_RESERVATIONS.ID.eq(reservationId))
                    .returning()
                    .fetchSingle();

            tx.insertInto(CREDIT_LEDGER)
                    .set(CREDIT_LEDGER.USER_ID, res.getUserId())
                    .set(CREDIT_LEDGER.ASSISTANT_ID, res.getAssistantId())
                    .set(CREDIT_LEDGER.RESERVATION_ID, reservationId)
                    .set(CREDIT_LEDGER.IDEMPOTENCY_KEY, idempotencyKey)
                    .set(CREDIT_LEDGER.KIND, CreditLedgerKind.USAGE.wireValue())
                    .set(CREDIT_LEDGER.SOURCE_TYPE, JooqSupport.wire(sourceType))
                    .set(CREDIT_LEDGER.PRODUCT_KEY, productKey == null ? "" : productKey)
                    .set(CREDIT_LEDGER.REASON, reason == null ? "" : reason)
                    .set(CREDIT_LEDGER.BILLABLE, billable)
                    .set(CREDIT_LEDGER.DELTA_USD_MICROS, -chargeMicros)
                    .set(CREDIT_LEDGER.BALANCE_AFTER_USD_MICROS, nextBalance)
                    .set(CREDIT_LEDGER.USAGE_LINES_JSON, JooqSupport.toJsonb(usageLinesJson, "[]"))
                    .set(CREDIT_LEDGER.CREATED_AT, now)
                    .onConflict(CREDIT_LEDGER.IDEMPOTENCY_KEY)
                    .doNothing()
                    .execute();

            return mapReservation(settled);
        });
    }

    @Override
    public CreditReservation release(UUID reservationId) {
        DomainPreconditions.requireNonNull(reservationId, "reservationId");
        return dsl.transactionResult(cfg -> releaseInTx(cfg.dsl(), reservationId, ReservationStatus.RELEASED));
    }

    @Override
    public int releaseExpiredReservations(Instant now, int batchLimit) {
        DomainPreconditions.requireNonNull(now, "now");
        DomainPreconditions.requirePositive(batchLimit, "batchLimit");
        List<UUID> expiredIds = dsl.select(CREDIT_RESERVATIONS.ID)
                .from(CREDIT_RESERVATIONS)
                .where(CREDIT_RESERVATIONS.STATUS.eq(ReservationStatus.RESERVED.wireValue())
                        .and(CREDIT_RESERVATIONS.EXPIRES_AT.le(JooqSupport.toOffsetDateTime(now))))
                .orderBy(CREDIT_RESERVATIONS.EXPIRES_AT.asc())
                .limit(batchLimit)
                .fetch(r -> r.value1());

        int count = 0;
        for (UUID id : expiredIds) {
            CreditReservation res = dsl.transactionResult(
                    cfg -> releaseInTx(cfg.dsl(), id, ReservationStatus.EXPIRED));
            if (res.status() == ReservationStatus.EXPIRED) {
                count++;
            }
        }
        return count;
    }

    @Override
    public List<CreditLedgerEntry> listLedger(UUID userId, CreditSourceType sourceFilter, Long beforeId, int limit) {
        DomainPreconditions.requireNonNull(userId, "userId");
        int bounded = Math.max(1, Math.min(100, limit));
        Condition where = CREDIT_LEDGER.USER_ID.eq(userId);
        if (sourceFilter != null) {
            where = where.and(CREDIT_LEDGER.SOURCE_TYPE.eq(JooqSupport.wire(sourceFilter)));
        }
        if (beforeId != null && beforeId > 0) {
            where = where.and(CREDIT_LEDGER.ID.lt(beforeId));
        }
        return dsl.selectFrom(CREDIT_LEDGER)
                .where(where)
                .orderBy(CREDIT_LEDGER.ID.desc())
                .limit(bounded)
                .fetch(JooqCreditRepository::mapLedger);
    }

    private CreditReservation releaseInTx(DSLContext tx, UUID reservationId, ReservationStatus targetStatus) {
        CreditReservationsRecord res = tx.selectFrom(CREDIT_RESERVATIONS)
                .where(CREDIT_RESERVATIONS.ID.eq(reservationId))
                .forUpdate()
                .fetchOptional()
                .orElseThrow(() -> new IllegalStateException("reservation not found: " + reservationId));

        if (!ReservationStatus.RESERVED.wireValue().equals(res.getStatus())) {
            return mapReservation(res);
        }

        CreditAccountsRecord account = tx.selectFrom(CREDIT_ACCOUNTS)
                .where(CREDIT_ACCOUNTS.USER_ID.eq(res.getUserId()))
                .forUpdate()
                .fetchSingle();

        long nextReserved = Math.max(0L, account.getReservedUsdMicros() - res.getReservedUsdMicros());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        tx.update(CREDIT_ACCOUNTS)
                .set(CREDIT_ACCOUNTS.RESERVED_USD_MICROS, nextReserved)
                .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                .where(CREDIT_ACCOUNTS.USER_ID.eq(res.getUserId()))
                .execute();

        CreditReservationsRecord updated = tx.update(CREDIT_RESERVATIONS)
                .set(CREDIT_RESERVATIONS.STATUS, targetStatus.wireValue())
                .set(CREDIT_RESERVATIONS.UPDATED_AT, now)
                .where(CREDIT_RESERVATIONS.ID.eq(reservationId))
                .returning()
                .fetchSingle();
        return mapReservation(updated);
    }

    private static CreditAccount mapAccount(CreditAccountsRecord r) {
        return new CreditAccount(
                r.getUserId(),
                Money.ofMicros(r.getBalanceUsdMicros()),
                Money.ofMicros(r.getReservedUsdMicros()),
                JooqSupport.wire(CreditAccountStatus.class, r.getStatus()),
                r.getFrozenReason(),
                JooqSupport.toInstant(r.getFrozenAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static CreditReservation mapReservation(CreditReservationsRecord r) {
        return new CreditReservation(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getIdempotencyKey(),
                r.getRunId(),
                JooqSupport.wire(CreditSourceType.class, r.getSourceType()),
                Money.ofMicros(r.getReservedUsdMicros()),
                r.getSettledUsdMicros() == null ? null : Money.ofMicros(r.getSettledUsdMicros()),
                JooqSupport.wire(ReservationStatus.class, r.getStatus()),
                JooqSupport.toInstant(r.getExpiresAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static CreditLedgerEntry mapLedger(CreditLedgerRecord r) {
        return new CreditLedgerEntry(
                r.getId(),
                r.getUserId(),
                r.getAssistantId(),
                r.getReservationId(),
                r.getIdempotencyKey(),
                JooqSupport.wire(CreditLedgerKind.class, r.getKind()),
                JooqSupport.wire(CreditSourceType.class, r.getSourceType()),
                r.getProductKey(),
                r.getReason(),
                r.getReferenceType(),
                r.getReferenceId(),
                r.getReversesEntryId(),
                Boolean.TRUE.equals(r.getBillable()),
                Money.ofMicros(r.getDeltaUsdMicros()),
                Money.ofMicros(r.getBalanceAfterUsdMicros()),
                JooqSupport.fromJsonb(r.getUsageLinesJson(), RawJson.EMPTY_ARRAY),
                JooqSupport.toInstant(r.getCreatedAt()));
    }
}
