package com.logpod.processor.repository;

import com.logpod.processor.document.LogDocument;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface LogRepository extends ElasticsearchRepository<LogDocument, String> {
    Page<LogDocument> findByService(String service, Pageable pageable);
    Page<LogDocument> findByLevel(String level, Pageable pageable);
    Page<LogDocument> findByServiceAndLevel(String service, String level, Pageable pageable);
}
