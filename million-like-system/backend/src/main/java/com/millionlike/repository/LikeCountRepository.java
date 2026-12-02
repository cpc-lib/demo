package com.millionlike.repository;

import com.millionlike.domain.LikeCountEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LikeCountRepository extends JpaRepository<LikeCountEntity, Long> {
    Optional<LikeCountEntity> findByBizTypeAndTargetId(String bizType, Long targetId);

    List<LikeCountEntity> findAllByOrderByUpdatedAtDesc(Pageable pageable);
}
