package com.socialapp.fanpage.repository;

import com.socialapp.fanpage.entity.AmenityDefinition;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AmenityDefinitionRepository extends JpaRepository<AmenityDefinition, String> {

    List<AmenityDefinition> findAllByOrderByDisplayOrderAscIdAsc();
}
