package app.maltese.yuki.domain.shared;

/**
 * Enum stored in the database and JSON wire contracts as a stable lower-case string.
 */
public interface WireEnum {

    String wireValue();
}
