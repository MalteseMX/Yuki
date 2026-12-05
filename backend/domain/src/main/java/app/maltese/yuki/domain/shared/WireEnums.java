package app.maltese.yuki.domain.shared;

/**
 * Strict parser for {@link WireEnum} database and API wire values.
 */
public final class WireEnums {

    private WireEnums() {
    }

    public static <E extends Enum<E> & WireEnum> E fromWire(Class<E> type, String wireValue) {
        DomainPreconditions.requireNonNull(wireValue, "wireValue");
        for (E candidate : type.getEnumConstants()) {
            if (candidate.wireValue().equals(wireValue)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException(
                "unknown " + type.getSimpleName() + " wire value: " + wireValue);
    }
}
