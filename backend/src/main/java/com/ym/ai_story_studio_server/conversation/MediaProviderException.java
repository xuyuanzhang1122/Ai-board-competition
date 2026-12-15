package com.ym.ai_story_studio_server.conversation;

/**
 * Error from an external media generation provider.
 * Extends IllegalStateException for compatibility with callers catching RuntimeException/IllegalStateException.
 */
public final class MediaProviderException extends IllegalStateException {
    private final String provider;
    private final int statusCode;
    private final boolean transientError;

    public MediaProviderException(String provider, int statusCode, boolean transientError, String message) {
        super(message);
        this.provider = provider;
        this.statusCode = statusCode;
        this.transientError = transientError;
    }

    public MediaProviderException(String provider, int statusCode, boolean transientError, String message, Throwable cause) {
        super(message, cause);
        this.provider = provider;
        this.statusCode = statusCode;
        this.transientError = transientError;
    }

    public String provider() { return provider; }
    public int statusCode() { return statusCode; }
    public boolean isTransient() { return transientError; }

    public static boolean isTransientStatus(int statusCode) {
        return statusCode == 429 || statusCode >= 500;
    }
}
