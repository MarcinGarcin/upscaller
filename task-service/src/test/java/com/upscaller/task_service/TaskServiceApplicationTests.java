package com.upscaller.task_service;

import org.junit.jupiter.api.Test;
import io.minio.MinioClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

@SpringBootTest
class TaskServiceApplicationTests {

    @MockBean
    MinioClient minioClient; // no MinIO needed to load the context

    @Test
    void contextLoads() {
    }

}