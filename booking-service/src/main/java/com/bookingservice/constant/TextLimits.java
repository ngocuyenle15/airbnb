package com.bookingservice.constant;

/** Cuts free text to its column length so a long note cannot fail (and roll back) a business operation. */
public final class TextLimits {
    public static final int CANCELLATION_REASON = 500;
    public static final int REFUND_DETAILS = 1000;

    private TextLimits() {
    }

    public static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        // Never cut a surrogate pair in half: PostgreSQL rejects the lone half as invalid UTF-8.
        int end = Character.isHighSurrogate(value.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return value.substring(0, end);
    }
}
