package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.repository.DocumentRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** Queues missing first-page covers for existing documents after startup. */
@Service
public class DocumentCoverBackfillService {
    private static final Logger LOGGER = LoggerFactory.getLogger(DocumentCoverBackfillService.class);
    private final DocumentRepository documents;
    private final DocumentCoverService covers;
    private volatile Thread backfillThread;

    public DocumentCoverBackfillService(DocumentRepository documents, DocumentCoverService covers) {
        this.documents = documents;
        this.covers = covers;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (backfillThread != null) return;
        Thread thread = new Thread(this::backfill, "document-cover-backfill");
        thread.setDaemon(true);
        backfillThread = thread;
        thread.start();
    }

    private void backfill() {
        int page = 0;
        int queued = 0;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                var batch = documents.findAll(PageRequest.of(page++, 50));
                for (Document document : batch.getContent()) {
                    if (covers.exists(document.getManualCoverKey())
                            || !covers.isPending(document.getFilePath(), document.getFileType())) continue;
                    while (covers.statistics().get("pending") >= 90) Thread.sleep(200);
                    if (covers.enqueue(document.getFilePath(), document.getFileType())) queued++;
                }
                if (!batch.hasNext()) break;
            }
            LOGGER.info("Đã xếp hàng tạo ảnh bìa cho {} PDF cũ", queued);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException exception) {
            LOGGER.warn("Chưa thể duyệt PDF cũ để tạo bìa ({})", exception.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void stop() {
        Thread thread = backfillThread;
        if (thread != null) thread.interrupt();
    }
}
