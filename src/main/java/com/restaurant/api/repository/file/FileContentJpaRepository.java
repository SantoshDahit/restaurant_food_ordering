package com.restaurant.api.repository.file;

import com.restaurant.api.entity.FileContent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FileContentJpaRepository extends JpaRepository<FileContent, String> {
}
