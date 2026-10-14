package com.upscaller.inference_worker.error;

/** Retrying will not help (bad input, unsupported format, too large). Reported as FAILED. */
public class PermanentProcessingException extends RuntimeException {
    public PermanentProcessingException(String message) {
        super(message);
    }
}
