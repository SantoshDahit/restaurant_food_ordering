package com.restaurant.api.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Bytes of an uploaded image. Kept apart from {@link File} so metadata lookups never load them. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "file_content")
public class FileContent {

    @Id
    @Column(name = "file_code")
    private String fileCode;

    @Column(name = "content_type", nullable = false, length = 50)
    private String contentType;

    @Column(name = "data", nullable = false, columnDefinition = "mediumblob")
    private byte[] data;

    public FileContent(String fileCode, String contentType, byte[] data) {
        this.fileCode = fileCode;
        this.contentType = contentType;
        this.data = data;
    }
}
