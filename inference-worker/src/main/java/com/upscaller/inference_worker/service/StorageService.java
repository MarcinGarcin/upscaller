package com.upscaller.inference_worker.service;

import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.error.TransientProcessingException;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.errors.ErrorResponseException;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

@Slf4j
@Service
@RequiredArgsConstructor
public class StorageService {

    private final MinioClient minioClient;

    @Value("${minio.bucket-name}")
    private String bucketName;

    // Runs at startup. If MinIO is unreachable or the bucket cannot be created,
    // the context fails and the container restarts (fail fast).
    @PostConstruct
    void ensureBucket() {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucketName).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucketName).build());
                log.info("Created MinIO bucket '{}'", bucketName);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialise MinIO bucket '" + bucketName + "'", e);
        }
    }

    public byte[] download(String key) {
        try (InputStream in = minioClient.getObject(
                GetObjectArgs.builder().bucket(bucketName).object(key).build())) {
            return in.readAllBytes();
        } catch (ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) {
                throw new PermanentProcessingException("Input object not found: " + key);
            }
            throw new TransientProcessingException("Failed to download " + key, e);
        } catch (Exception e) {
            throw new TransientProcessingException("Failed to download " + key, e);
        }
    }

    public void upload(String key, byte[] data, String contentType) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(data)) {
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(bucketName)
                    .object(key)
                    .stream(in, data.length, -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception e) {
            throw new TransientProcessingException("Failed to upload " + key, e);
        }
    }
}
