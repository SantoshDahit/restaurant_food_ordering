package com.restaurant.api.service;

import com.restaurant.api.constant.FileType;
import com.restaurant.api.entity.File;
import com.restaurant.api.entity.FileContent;
import com.restaurant.api.exception.ApiException;
import com.restaurant.api.exception.ErrorCode;
import com.restaurant.api.repository.file.FileContentJpaRepository;
import com.restaurant.api.repository.file.FileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Stores uploaded images in the database and serves them back. */
@Service
@RequiredArgsConstructor
public class FileContentService {
    private static final long MAX_BYTES = 2 * 1024 * 1024;

    private final FileRepository fileRepository;
    private final FileContentJpaRepository fileContentRepository;

    @Transactional
    public File storeImage(MultipartFile upload) {
        if (upload.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        if (upload.getSize() > MAX_BYTES) throw new ApiException(ErrorCode.FILE_TOO_LARGE);
        byte[] data;
        try {
            data = upload.getBytes();
        } catch (IOException e) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        String contentType = detectImageType(data);

        File file = new File(null, FileType.IMAGE);
        file.markSuccess("/api/v1/files/" + file.getCode() + "/content");
        File saved = fileRepository.save(file);
        fileContentRepository.save(new FileContent(saved.getCode(), contentType, data));
        return saved;
    }

    @Transactional(readOnly = true)
    public FileContent getContent(String code) {
        return fileContentRepository.findById(code)
                .orElseThrow(() -> new ApiException(ErrorCode.FILE_NOT_FOUND));
    }

    /**
     * Decide the type from the bytes, never from the client's claim: content is
     * served from our own origin, so HTML or SVG must not get through as an image.
     */
    private static String detectImageType(byte[] d) {
        if (d.length > 12) {
            if ((d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) return "image/jpeg";
            if ((d[0] & 0xFF) == 0x89 && "PNG".equals(ascii(d, 1, 3))) return "image/png";
            if ("RIFF".equals(ascii(d, 0, 4)) && "WEBP".equals(ascii(d, 8, 4))) return "image/webp";
        }
        throw new ApiException(ErrorCode.INVALID_FILE_TYPE);
    }

    private static String ascii(byte[] d, int offset, int length) {
        return new String(d, offset, length, StandardCharsets.US_ASCII);
    }
}
