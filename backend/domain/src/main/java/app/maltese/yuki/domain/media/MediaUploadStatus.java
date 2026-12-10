package app.maltese.yuki.domain.media;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum MediaUploadStatus implements WireEnum {
    PENDING("pending"),
    UPLOADED("uploaded"),
    FAILED("failed");

    private final String wireValue;

    MediaUploadStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static MediaUploadStatus fromWire(String raw) {
        return WireEnums.fromWire(MediaUploadStatus.class, raw);
    }
}
