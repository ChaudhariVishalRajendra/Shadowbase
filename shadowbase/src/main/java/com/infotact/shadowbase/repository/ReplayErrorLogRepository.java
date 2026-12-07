package com.infotact.shadowbase.repository;

import com.infotact.shadowbase.entity.ReplayErrorLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReplayErrorLogRepository extends JpaRepository<ReplayErrorLog, Long> {

    List<ReplayErrorLog> findBySessionIdOrderByIdDesc(Long sessionId);

    List<ReplayErrorLog> findTop50ByOrderByIdDesc();
}
