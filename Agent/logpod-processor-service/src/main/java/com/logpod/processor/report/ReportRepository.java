package com.logpod.processor.report;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReportRepository extends MongoRepository<ReportDocument, String> {
    Page<ReportDocument> findAllByOrderByGeneratedAtDesc(Pageable pageable);
    List<ReportDocument> findByIntervalLabelOrderByGeneratedAtDesc(String intervalLabel);
    List<ReportDocument> findTop10ByOrderByGeneratedAtDesc();
}
