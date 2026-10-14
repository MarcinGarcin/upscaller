package com.upscaller.task_service.validation;

import com.upscaller.task_service.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UploadValidatorTest {

    private final UploadValidator validator = new UploadValidator(100);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    @Test
    void detectsTypeFromMagicBytes() {
        assertEquals(UploadValidator.ImageType.PNG,
                validator.validate(new MockMultipartFile("file", "../../etc/passwd", "image/png", PNG)));
        assertEquals(UploadValidator.ImageType.JPEG, validator.validate(
                new MockMultipartFile("file", "x", "image/jpg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1})));
    }

    @Test
    void sizeLimitIs413() {
        byte[] big = new byte[101];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        ApiException e = assertThrows(ApiException.class,
                () -> validator.validate(new MockMultipartFile("file", "a.png", "image/png", big)));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, e.getStatus());
    }

    @Test
    void truncatedHeaderIs415() {
        ApiException e = assertThrows(ApiException.class,
                () -> validator.validate(new MockMultipartFile("file", "a.png", "image/png", new byte[]{(byte) 0x89, 'P'})));
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, e.getStatus());
    }
}
