-- Uploaded images are stored in the database, so uploads work on hosts without
-- a persistent disk or object storage. The API limits uploads to 2 MB.
CREATE TABLE file_content
(
    file_code    VARCHAR(255) NOT NULL,
    content_type VARCHAR(50)  NOT NULL,
    data         MEDIUMBLOB   NOT NULL,
    PRIMARY KEY (file_code),
    CONSTRAINT fk_file_content_file FOREIGN KEY (file_code) REFERENCES file (code)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
