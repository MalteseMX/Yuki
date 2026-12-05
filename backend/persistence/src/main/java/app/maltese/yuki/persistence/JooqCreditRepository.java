package app.maltese.yuki.persistence;

import app.maltese.yuki.domain.billing.CreditAccount;
import app.maltese.yuki.domain.billing.CreditRepository;
import app.maltese.yuki.domain.billing.CreditReservation;
import app.maltese.yuki.domain.billing.ReservationStatus;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.domain.shared.Money;
import app.maltese.yuki.persistence.jooq.tables.records.CreditAccountsRecord;
import app.maltese.yuki.persistence.jooq.tables.records.CreditReservationsRecord;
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
            String idempotencyKey,
            String category,
            String source,
            Money delta,
            String metadataJson) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(idempotencyKey, "idempotencyKey");
        DomainPreconditions.requireNonBlank(category, "category");
        DomainPreconditions.requireNonBlank(source, "source");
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

            long nextBalance = Math.addExact(account.getBalanceMicros(), delta.micros());
            if (nextBalance < account.getReservedMicros()) {
                throw new IllegalStateException("insufficient available credits for adjustment");
            }

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            CreditAccountsRecord updated = tx.update(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.BALANCE_MICROS, nextBalance)
                    .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                    .returning()
                    .fetchSingle();

            tx.insertInto(CREDIT_LEDGER)
                    .set(CREDIT_LEDGER.USER_ID, userId)
                    .set(CREDIT_LEDGER.IDEMPOTENCY_KEY, idempotencyKey)
                    .set(CREDIT_LEDGER.CATEGORY, category)
                    .set(CREDIT_LEDGER.SOURCE, source)
                    .set(CREDIT_LEDGER.BILLABLE, true)
                    .set(CREDIT_LEDGER.DELTA_MICROS, delta.micros())
                    .set(CREDIT_LEDGER.BALANCE_AFTER_MICROS, nextBalance)
                    .set(CREDIT_LEDGER.METADATA_JSON, JooqSupport.toJsonb(metadataJson, "{}"))
                    .set(CREDIT_LEDGER.OCCURRED_AT, now)
                    .execute();

            return mapAccount(updated);
        });
    }

    @Override
    public CreditReservation reserve(
            UUID userId,
            String idempotencyKey,
            UUID runId,
            String source,
            Money amount,
            Instant expiresAt) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(idempotencyKey, "idempotencyKey");
        DomainPreconditions.requireNonBlank(source, "source");
        DomainPreconditions.requireNonNull(amount, "amount");
        DomainPreconditions.requirePositive(amount.micros(), "amount");
        DomainPreconditions.requireNonNull(expiresAt, "expiresAt");

        return dsl.transactionResult(cfg -> {
            DSLContext tx = cfg.dsl();
            Optional<CreditReservationsRecord> existing = tx.selectFrom(CREDIT_RESERVATIONS)
                    .where(CREDIT_RESERVATIONS.IDEMPOTENCY_KEY.eq(idempotencyKey))
                    .fetchOptional();
            if (existing.isPresent()) {
                return mapReservation(existing.get());
            }

            tx.insertInto(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.USER_ID, userId)
                    .onConflict(CREDIT_ACCOUNTS.USER_ID)
                    .doNothing()
                    .execute();

            CreditAccountsRecord account = tx.selectFrom(CREDIT_ACCOUNTS)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                    .forUpdate()
                    .fetchSingle();

            if (Boolean.TRUE.equals(account.getFrozen())) {
                throw new IllegalStateException("credit account is frozen");
            }
            long available = account.getBalanceMicros() - account.getReservedMicros();
            if (available < amount.micros()) {
                throw new IllegalStateException("insufficient credits: available=" + available + " required=" + amount.micros());
            }

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            tx.update(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.RESERVED_MICROS, account.getReservedMicros() + amount.micros())
                    .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(userId))
                    .execute();

            CreditReservationsRecord inserted = tx.insertInto(CREDIT_RESERVATIONS)
                    .set(CREDIT_RESERVATIONS.USER_ID, userId)
                    .set(CREDIT_RESERVATIONS.IDEMPOTENCY_KEY, idempotencyKey)
                    .set(CREDIT_RESERVATIONS.RUN_ID, runId)
                    .set(CREDIT_RESERVATIONS.SOURCE, source)
                    .set(CREDIT_RESERVATIONS.RESERVED_MICROS, amount.micros())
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
            String category,
            String source,
            boolean billable,
            Money actualCost,
            String metadataJson) {
        DomainPreconditions.requireNonNull(reservationId, "reservationId");
        DomainPreconditions.requireNonBlank(idempotencyKey, "idempotencyKey");
        DomainPreconditions.requireNonBlank(category, "category");
        DomainPreconditions.requireNonBlank(source, "source");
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
            long nextReserved = account.getReservedMicros() - res.getReservedMicros();
            long nextBalance = account.getBalanceMicros() - chargeMicros;
            if (nextReserved < 0) {
                throw new IllegalStateException("reserved balance underflow for user " + res.getUserId());
            }
            if (nextBalance < nextReserved) {
                // Clamp charge to available balance if actual exceeded pre-reserved estimate slightly,
                // preventing CHECK constraint violation while recording full actual usage in metadata.
                chargeMicros = Math.max(0L, account.getBalanceMicros() - nextReserved);
                nextBalance = account.getBalanceMicros() - chargeMicros;
            }

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            tx.update(CREDIT_ACCOUNTS)
                    .set(CREDIT_ACCOUNTS.BALANCE_MICROS, nextBalance)
                    .set(CREDIT_ACCOUNTS.RESERVED_MICROS, nextReserved)
                    .set(CREDIT_ACCOUNTS.UPDATED_AT, now)
                    .where(CREDIT_ACCOUNTS.USER_ID.eq(res.getUserId()))
                    .execute();

            CreditReservationsRecord settled = tx.update(CREDIT_RESERVATIONS)
                    .set(CREDIT_RESERVATIONS.SETTLED_MICROS, chargeMicros)
                    .set(CREDIT_RESERVATIONS.STATUS, ReservationStatus.SETTLED.wireValue())
                    .set(CREDIT_RESERVATIONS.UPDATED_AT, now)
                    .where(CREDIT_RESERVATIONS.ID.eq(reservationId))
                    .returning()
                    .fetchSingle();

            tx.insertInto(CREDIT_LEDGER)
                    .set(CREDIT_LEDGER.USER_ID, res.getUserId())
                    .set(CREDIT_LEDGER.RESERVATION_ID, reservationId)
                    .set(CREDIT_LEDGER.IDEMPOTENCY_KEY, idempotencyKey)
                    .set(CREDIT_LEDGER.CATEGORY, category)
                    .set(CREDIT_LEDGER.SOURCE, source)
                    .set(CREDIT_LEDGER.BILLABLE, billable)
                    .set(CREDIT_LEDGER.DELTA_MICROS, -chargeMicros)
                    .set(CREDIT_LEDGER.BALANCE_AFTER_MICROS, nextBalance)
                    .set(CREDIT_LEDGER.METADATA_JSON, JooqSupport.toJsonb(metadataJson, "{}"))
                    .set(CREDIT_LEDGER.OCCURRED_AT, now)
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

        long nextReserved = Math.max(0L, account.getReservedMicros() - res.getReservedMicros());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        tx.update(CREDIT_ACCOUNTS)
                .set(CREDIT_ACCOUNTS.RESERVED_MICROS, nextReserved)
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
                Money.ofMicros(r.getBalanceMicros()),
                Money.ofMicros(r.getReservedMicros()),
                Boolean.TRUE.equals(r.getFrozen()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }

    private static CreditReservation mapReservation(CreditReservationsRecord r) {
        return new CreditReservation(
                r.getId(),
                r.getUserId(),
                r.getIdempotencyKey(),
                r.getRunId(),
                r.getSource(),
                Money.ofMicros(r.getReservedMicros()),
                r.getSettledMicros() == null ? null : Money.ofMicros(r.getSettledMicros()),
                JooqSupport.wire(ReservationStatus.class, r.getStatus()),
                JooqSupport.toInstant(r.getExpiresAt()),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
