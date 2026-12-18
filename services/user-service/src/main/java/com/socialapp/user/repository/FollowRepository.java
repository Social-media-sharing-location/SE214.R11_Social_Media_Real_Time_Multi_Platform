package com.socialapp.user.repository;

import com.socialapp.user.entity.Follow;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface FollowRepository extends JpaRepository<Follow, String> {
    Optional<Follow> findByFollowerIdAndFolloweeId(String followerId, String followeeId);
    boolean existsByFollowerIdAndFolloweeId(String followerId, String followeeId);
    Page<Follow> findByFollowerId(String followerId, Pageable pageable);

    @Query("select f from Follow f where f.followerId = :followerId "
            + "and not exists (select b from Block b where "
            + "(b.blockerId = :followerId and b.blockedId = f.followeeId) "
            + "or (b.blockerId = f.followeeId and b.blockedId = :followerId)) "
            + "order by f.createdAt desc")
    Page<Follow> findActiveFollowing(@Param("followerId") String followerId, Pageable pageable);
    Page<Follow> findByFolloweeId(String followeeId, Pageable pageable);
    java.util.List<Follow> findAllByFolloweeId(String followeeId);
    long countByFollowerId(String followerId);
    long countByFolloweeId(String followeeId);
}
