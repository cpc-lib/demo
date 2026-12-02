package com.millionlike.repository;

import com.millionlike.domain.ContentItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ContentItemRepository extends JpaRepository<ContentItemEntity, Long> {
    List<ContentItemEntity> findAllByOrderByIdAsc();
}
