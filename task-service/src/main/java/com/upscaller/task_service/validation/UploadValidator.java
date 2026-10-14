package com.upscaller.task_service.validation;

import com.upscaller.task_service.error.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Set;

/** Validates uploads: non-empty, size limit, allowed declared content type, matching magic bytes. */
@Component
public class UploadValidator {

    public enum ImageType {
        PNG("image/png", "png"), JPEG("image/jpeg", "jpg"), WEBP("image/webp", "webp");

        public final String contentType;
        public final String extension;

        ImageType(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }
    }

    private static final Set<String> ALLOWED_DECLARED = Set.of("image/png", "image/jpeg", "image/jpg", "image/webp");

    private final long maxBytes;

    public UploadValidator(@Value("${upload.max-bytes:26214400}") long maxBytes) {
        this.maxBytes = maxBytes;
    }

    /** @return the type detected from magic bytes; throws {@link ApiException} (400/413/415) otherwise */
    public ImageType validate(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Uploaded file is empty");
        }
        if (file.getSize() > maxBytes) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "File exceeds the maximum size of " + maxBytes + " bytes");
        }
        String declared = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT).trim();
        int semi = declared.indexOf(';');
        if (semi >= 0) declared = declared.substring(0, semi).trim();
        if (!ALLOWED_DECLARED.contains(declared)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Unsupported content type '" + declared + "'. Allowed: image/png, image/jpeg, image/webp");
        }

        byte[] head = new byte[12];
        int n;
        try (InputStream in = file.getInputStream()) {
            n = in.readNBytes(head, 0, head.length);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Uploaded file cannot be read");
        }
        ImageType detected = detect(head, n);
        if (detected == null) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "File content is not a valid PNG, JPEG or WebP image");
        }
        String normalized = declared.equals("image/jpg") ? "image/jpeg" : declared;
        if (!normalized.equals(detected.contentType)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Declared content type '" + declared + "' does not match file content (" + detected.contentType + ")");
        }
        return detected;
    }

    static ImageType detect(byte[] h, int n) {
        if (n >= 8 && (h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G'
                && h[4] == 0x0D && h[5] == 0x0A && h[6] == 0x1A && h[7] == 0x0A) {
            return ImageType.PNG;
        }
        if (n >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) {
            return ImageType.JPEG;
        }
        if (n >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') {
            return ImageType.WEBP;
        }
        return null;
    }
}
