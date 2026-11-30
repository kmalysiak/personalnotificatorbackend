package pl.kmalysiak.notificator.model;

/**
 * @param level ważność ustalana w szablonie ({@code <#assign level="error">}): info albo error;
 *              brak lub nieznana wartość = info (nigdy null - idzie też do FCM)
 */
public record NotificationData(String entityFriendlyName, String type, String msg, String timestamp, String level) {

    public static final String LEVEL_INFO = "info";
    public static final String LEVEL_ERROR = "error";

    public NotificationData {
        level = LEVEL_ERROR.equals(level) ? LEVEL_ERROR : LEVEL_INFO;
    }

    public NotificationData(String entityFriendlyName, String type, String msg, String timestamp) {
        this(entityFriendlyName, type, msg, timestamp, LEVEL_INFO);
    }
}
