package com.upscaller.inference_worker.error;

/** Infrastructure problem (MinIO/broker unreachable). Retried by Spring AMQP. */
public class TransientProcessingException extends RuntimeException {
    public TransientProcessingException(String message, Throwable cause) {
        super(message, cause);
    }
}
