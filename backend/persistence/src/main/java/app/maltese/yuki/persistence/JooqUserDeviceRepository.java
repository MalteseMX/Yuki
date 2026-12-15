package app.maltese.yuki.persistence;

import app.maltese.yuki.common.id.UuidV7;
import app.maltese.yuki.domain.account.DevicePlatform;
import app.maltese.yuki.domain.account.UserDevice;
import app.maltese.yuki.domain.account.UserDeviceRepository;
import app.maltese.yuki.domain.shared.DomainPreconditions;
import app.maltese.yuki.persistence.jooq.tables.records.UserDevicesRecord;
import org.jooq.DSLContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static app.maltese.yuki.persistence.jooq.tables.UserDevices.USER_DEVICES;

public final class JooqUserDeviceRepository implements UserDeviceRepository {

    private final DSLContext dsl;

    public JooqUserDeviceRepository(DSLContext dsl) {
        this.dsl = DomainPreconditions.requireNonNull(dsl, "dsl");
    }

    @Override
    public UserDevice upsertPushToken(UUID userId, String deviceId, DevicePlatform platform, String pushToken) {
        DomainPreconditions.requireNonNull(userId, "userId");
        DomainPreconditions.requireNonBlank(deviceId, "deviceId");
        DomainPreconditions.requireNonNull(platform, "platform");
        String token = pushToken == null ? "" : pushToken;
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        UserDevicesRecord record = dsl.insertInto(USER_DEVICES)
                .set(USER_DEVICES.ID, UuidV7.next())
                .set(USER_DEVICES.USER_ID, userId)
                .set(USER_DEVICES.DEVICE_ID, deviceId.trim())
                .set(USER_DEVICES.PLATFORM, JooqSupport.wire(platform))
                .set(USER_DEVICES.PUSH_TOKEN, token)
                .onConflict(USER_DEVICES.USER_ID, USER_DEVICES.DEVICE_ID)
                .doUpdate()
                .set(USER_DEVICES.PLATFORM, JooqSupport.wire(platform))
                .set(USER_DEVICES.PUSH_TOKEN, token)
                .set(USER_DEVICES.UPDATED_AT, now)
                .returning()
                .fetchSingle();
        return map(record);
    }

    @Override
    public List<UserDevice> listByUser(UUID userId) {
        DomainPreconditions.requireNonNull(userId, "userId");
        return dsl.selectFrom(USER_DEVICES)
                .where(USER_DEVICES.USER_ID.eq(userId))
                .orderBy(USER_DEVICES.UPDATED_AT.desc())
                .fetch(JooqUserDeviceRepository::map);
    }

    private static UserDevice map(UserDevicesRecord r) {
        return new UserDevice(
                r.getId(),
                r.getUserId(),
                r.getDeviceId(),
                JooqSupport.wire(DevicePlatform.class, r.getPlatform()),
                r.getPushToken(),
                JooqSupport.toInstant(r.getCreatedAt()),
                JooqSupport.toInstant(r.getUpdatedAt()));
    }
}
