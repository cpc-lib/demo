package com.millionlike.repository;

import com.millionlike.domain.LikeRecordEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LikeRecordRepository extends JpaRepository<LikeRecordEntity, Long> {
    Optional<LikeRecordEntity> findByBizTypeAndTargetIdAndUserId(String bizType, Long targetId, String userId);

    @Query("select count(r) from LikeRecordEntity r "
            + "where r.bizType = :bizType and r.targetId = :targetId and r.status = 1")
    long countLikedByBizTypeAndTargetId(@Param("bizType") String bizType, @Param("targetId") Long targetId);

    @Query("select r.targetId, count(r) from LikeRecordEntity r "
            + "where r.bizType = :bizType and r.targetId in :targetIds and r.status = 1 "
            + "group by r.targetId")
    List<Object[]> countLikedGroupedByBizTypeAndTargetIds(@Param("bizType") String bizType,
                                                          @Param("targetIds") Collection<Long> targetIds);

    @Query("select r.userId from LikeRecordEntity r "
            + "where r.bizType = :bizType and r.targetId = :targetId and r.status = 1 "
            + "order by r.id")
    List<String> findLikedUserIds(@Param("bizType") String bizType,
                                  @Param("targetId") Long targetId,
                                  Pageable pageable);
}
