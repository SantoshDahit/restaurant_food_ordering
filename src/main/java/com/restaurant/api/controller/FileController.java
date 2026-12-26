package com.restaurant.api.controller;

import com.restaurant.api.entity.FileContent;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import java.time.Duration;
import com.restaurant.api.constant.FileType;
import com.restaurant.api.dto.FileDto;
import com.restaurant.api.dto.PreSignedUrlDto;
import com.restaurant.api.entity.File;
import com.restaurant.api.mapper.FileMapper;
import com.restaurant.api.service.FileContentService;
import com.restaurant.api.service.FilePresignedUrlService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/v1/files")
@RequiredArgsConstructor
public class FileController {
    private final FileMapper fileMapper;
    private final FilePresignedUrlService filePresignedUrlService;
    private final FileContentService fileContentService;

    @GetMapping("/{code}")
    public FileDto.Response getByCode(@PathVariable String code) {
        File entity = filePresignedUrlService.getById(code);
        return fileMapper.toResponse(entity);
    }

    @PostMapping("/pre-signed-url")
    public List<PreSignedUrlDto.Response> generatePreSignedUrl(@RequestBody List<PreSignedUrlDto.Request> requests) {
        return filePresignedUrlService.generatePreSignedUrls(requests, 15);
    }

    /** Upload an image; its bytes are stored in the database. */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public FileDto.Response upload(@RequestPart("file") MultipartFile file) {
        return fileMapper.toResponse(fileContentService.storeImage(file));
    }

    /** Public image bytes. A file's content never changes, so browsers may cache it for good. */
    @GetMapping("/{code}/content")
    public ResponseEntity<byte[]> content(@PathVariable String code) {
        FileContent content = fileContentService.getContent(code);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.getContentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .body(content.getData());
    }
}
