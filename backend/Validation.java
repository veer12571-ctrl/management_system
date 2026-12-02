/** Server-side validation shared by all API handlers. */
public final class Validation {

    private Validation() {}

    public static boolean validName(String value) {
        return value != null && value.length() >= 2 && value.length() <= 100;
    }

    public static boolean validEmail(String value) {
        return value != null && value.length() >= 5 && value.length() <= 255
                && value.matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    }

    public static boolean validMobile(String value) {
        return value != null && value.matches("[0-9]{10,15}");
    }

    public static boolean validPassword(String value) {
        return value != null && value.length() >= 8 && value.length() <= 128;
    }

    public static boolean validUsername(String value) {
        return value != null && value.matches("[A-Za-z0-9_.-]{3,50}");
    }

    public static boolean validNetwork(String value) {
        return value != null && !value.isEmpty() && value.length() <= 50;
    }

    public static boolean validUpc(String value) {
        return value != null && value.matches("[A-Za-z0-9-]{4,30}");
    }

    public static boolean validNotes(String value) {
        return value == null || value.length() <= 1000;
    }

    public static boolean validRequestId(String value) {
        return value != null && value.matches("MNP-[A-Za-z0-9-]{4,28}");
    }
}
