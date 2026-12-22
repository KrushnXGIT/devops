package io.driftwatch;

/** A failed model call. {@link #retryable()} decides whether the caller should try again. */
public class ProviderException extends Exception {

    private final boolean retryable;
    private final int status;

    public ProviderException(String message, boolean retryable) {
        this(message, retryable, -1, null);
    }

    public ProviderException(String message, boolean retryable, Throwable cause) {
        this(message, retryable, -1, cause);
    }

    public ProviderException(String message, boolean retryable, int status, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
        this.status = status;
    }

    public boolean retryable() {
        return retryable;
    }

    public int status() {
        return status;
    }

    /** 429 and 5xx are worth retrying; 4xx client errors are not. */
    public static boolean isRetryableStatus(int status) {
        return status == 408 || status == 409 || status == 425 || status == 429 || status >= 500;
    }
}
