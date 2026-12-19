package com.bcd.llmaddon.provider;

public class ProviderException extends Exception {

    private final int statusCode;
    private final boolean retryable;

    public ProviderException(String message, int statusCode, boolean retryable, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    public int statusCode() {
        return statusCode;
    }

    public boolean retryable() {
        return retryable;
    }

    public static ProviderException network(String message, Throwable cause) {
        return new ProviderException(message, -1, true, cause);
    }

    public static ProviderException timeout(String message) {
        return new ProviderException(message, -2, true, null);
    }

    public static ProviderException http(int code, String body) {
        String detail = body == null ? "" : body.strip();
        if (detail.length() > 300) {
            detail = detail.substring(0, 300) + "…";
        }
        boolean retryable = code == 408 || code == 429 || code >= 500;
        return new ProviderException("HTTP " + code + (detail.isEmpty() ? "" : "：" + detail),
                code, retryable, null);
    }

    public static ProviderException empty(String message) {
        return new ProviderException(message, -3, true, null);
    }
}
