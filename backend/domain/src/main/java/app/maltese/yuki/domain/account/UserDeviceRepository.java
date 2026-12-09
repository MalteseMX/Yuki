package app.maltese.yuki.domain.account;

import java.util.List;
import java.util.UUID;

public interface UserDeviceRepository {

    UserDevice upsertPushToken(UUID userId, String deviceId, DevicePlatform platform, String pushToken);

    List<UserDevice> listByUser(UUID userId);
}
