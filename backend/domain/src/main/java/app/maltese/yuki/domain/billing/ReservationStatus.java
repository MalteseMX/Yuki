package app.maltese.yuki.domain.billing;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum ReservationStatus implements WireEnum {
    RESERVED("reserved"),
    SETTLED("settled"),
    RELEASED("released"),
    EXPIRED("expired");

    private final String wireValue;

    ReservationStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static ReservationStatus fromWire(String raw) {
        return WireEnums.fromWire(ReservationStatus.class, raw);
    }
}
