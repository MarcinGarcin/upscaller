package com.upscaller.task_service.service;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import jakarta.annotation.PostConstruct;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import com.upscaller.task_service.validation.UploadValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StorageService {

    private final MinioClient minioClient;

    @Value("${minio.bucket-name}")
    private String bucketName;

    @PostConstruct
    void ensureBucket() {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucketName).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucketName).build());
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize bucket", e);
        }
    }

    public String upload(MultipartFile file, UploadValidator.ImageType type, String userId) throws Exception {
        // Only sanitised user id + random UUID + extension derived from the detected type:
        // the client-supplied filename never reaches the object key.
        String key = "users/" + userId.replaceAll("[^A-Za-z0-9_-]", "_") + "/" + UUID.randomUUID() + "." + type.extension;
        minioClient.putObject(
                PutObjectArgs.builder()
                        .bucket(bucketName)
                        .object(key)
                        .stream(file.getInputStream(), file.getSize(), -1)
                        .contentType(type.contentType)
                        .build()
        );
        return key;
    }

    /** Same key scheme as {@link #upload}, for content that is already in memory (retry). */
    public String uploadBytes(byte[] data, UploadValidator.ImageType type, String userId) throws Exception {
        String key = "users/" + userId.replaceAll("[^A-Za-z0-9_-]", "_") + "/" + UUID.randomUUID() + "." + type.extension;
        minioClient.putObject(PutObjectArgs.builder().bucket(bucketName).object(key)
                .stream(new java.io.ByteArrayInputStream(data), data.length, -1)
                .contentType(type.contentType).build());
        return key;
    }

    public void delete(String key) throws Exception {
        if (key != null) {
            minioClient.removeObject(io.minio.RemoveObjectArgs.builder().bucket(bucketName).object(key).build());
        }
    }

    /** Size and content type of a stored object. @throws io.minio.errors.ErrorResponseException NoSuchKey etc. */
    public ObjectInfo stat(String key) throws Exception {
        io.minio.StatObjectResponse r = minioClient.statObject(
                io.minio.StatObjectArgs.builder().bucket(bucketName).object(key).build());
        return new ObjectInfo(r.size(), r.contentType());
    }

    public record ObjectInfo(long size, String contentType) {
    }

    public InputStream download(String key) throws Exception {
        return minioClient.getObject(
                GetObjectArgs.builder()
                        .bucket(bucketName)
                        .object(key)
                        .build()
        );
    }
}