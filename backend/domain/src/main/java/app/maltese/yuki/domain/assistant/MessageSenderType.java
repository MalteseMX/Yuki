package app.maltese.yuki.domain.assistant;

import app.maltese.yuki.domain.shared.WireEnum;
import app.maltese.yuki.domain.shared.WireEnums;

public enum MessageSenderType implements WireEnum {
    USER("user"),
    SEND_MESSAGE_TOOL("send_message_tool"),
    SYSTEM("system");

    private final String wireValue;

    MessageSenderType(String wireValue) {
        this.wireValue = wireValue;
    }

    @Override
    public String wireValue() {
        return wireValue;
    }

    public static MessageSenderType fromWire(String raw) {
        return WireEnums.fromWire(MessageSenderType.class, raw);
    }
}
