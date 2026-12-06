package com.hieu.edurepo.upload;

import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.*;
import com.hieu.edurepo.assistant.metadata.AiMetadataGenerationService;
import com.hieu.edurepo.assistant.metadata.DocumentMetadataExtractionService;
import com.hieu.edurepo.assistant.metadata.DocumentMetadataExtractionService.StagedPdf;
import com.hieu.edurepo.assistant.metadata.MajorClassificationService;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.DocumentCoverService;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.upload.SmartUploadDtos.*;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * Unified Intelligent Document Ingestion Pipeline (BIG UPDATE V3):
 * - Dùng chung cho trang đăng tải tài liệu (Manual / AI-Assisted / Autonomous / Batch) và Chatbot.
 * - Quản lý tác vụ bền vững trong MySQL (không mất khi F5 hoặc chuyển trang; tự khôi phục khi restart).
 * - Giới hạn concurrency (3 luồng đồng thời) tránh bão request OpenAI khi tải hàng loạt.
 * - Cập nhật tiến trình thực tế theo từng giai đoạn qua SSE (không % giả, không timer giả).
 * - Không bao giờ tự công bố (PUBLISHED) khi chưa có quyết định kiểm duyệt hợp lệ.
 */
@Service
public class SmartDocumentUploadService {

    private static final Logger log = LoggerFactory.getLogger(SmartDocumentUploadService.class);
    private static final int MAX_BATCH_FILES = 15;
    private static final int MAX_CONCURRENT_WORKERS = 3;

    private final SmartUploadBatchRepository batchRepository;
    private final SmartUploadJobRepository jobRepository;
    private final DocumentIngestionReportRepository reportRepository;
    private final DocumentMetadataExtractionService extractionService;
    private final AiMetadataGenerationService metadataGenerationService;
    private final DocumentDuplicateDetectionService duplicateService;
    private final MetadataVerificationService verificationService;
    private final MajorClassificationService majorClassificationService;
    private final FileStorageService fileStorageService;
    private final DocumentCoverService coverService;
    private final DocumentRepository documentRepository;
    private final DocumentVersionRepository versionRepository;
    private final CategoryRepository categoryRepository;
    private final DepartmentRepository departmentRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final ObjectMapper json;
    private final Path stagingRoot;

    private final ExecutorService workerPool;
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> jobEmitters = new ConcurrentHashMap<>();
    private final Set<String> cancelledJobs = ConcurrentHashMap.newKeySet();

    @Autowired
    public SmartDocumentUploadService(
            SmartUploadBatchRepository batchRepository,
            SmartUploadJobRepository jobRepository,
            DocumentIngestionReportRepository reportRepository,
            DocumentMetadataExtractionService extractionService,
            AiMetadataGenerationService metadataGenerationService,
            DocumentDuplicateDetectionService duplicateService,
            MetadataVerificationService verificationService,
            MajorClassificationService majorClassificationService,
            FileStorageService fileStorageService,
            DocumentCoverService coverService,
            DocumentRepository documentRepository,
            DocumentVersionRepository versionRepository,
            CategoryRepository categoryRepository,
            DepartmentRepository departmentRepository,
            UserRepository userRepository,
            @Autowired(required = false) AuditLogService auditLogService,
            ObjectMapper json,
            @Value("${app.upload.dir:uploads}") String uploadDir
    ) {
        this.batchRepository = batchRepository;
        this.jobRepository = jobRepository;
        this.reportRepository = reportRepository;
        this.extractionService = extractionService;
        this.metadataGenerationService = metadataGenerationService;
        this.duplicateService = duplicateService;
        this.verificationService = verificationService;
        this.majorClassificationService = majorClassificationService;
        this.fileStorageService = fileStorageService;
        this.coverService = coverService;
        this.documentRepository = documentRepository;
        this.versionRepository = versionRepository;
        this.categoryRepository = categoryRepository;
        this.departmentRepository = departmentRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.json = json;
        this.stagingRoot = Paths.get(uploadDir, ".smart-staging").toAbsolutePath().normalize();
        this.workerPool = Executors.newFixedThreadPool(MAX_CONCURRENT_WORKERS, r -> {
            Thread t = new Thread(r, "edurepo-smart-upload");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdown() {
        workerPool.shutdownNow();
    }

    /**
     * Smart Recovery khi máy chủ khởi động lại: phát hiện các tác vụ bị gián đoạn giữa chừng.
     * Nếu tệp tạm vẫn còn -> đưa lại vào hàng đợi; nếu không -> đánh dấu FAILED có thể thử lại.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedJobsOnStartup() {
        try {
            List<String> inProgressStatuses = List.of(
                    JobStatus.QUEUED.name(), JobStatus.VALIDATING.name(), JobStatus.EXTRACTING.name(),
                    JobStatus.ANALYZING.name(), JobStatus.CLASSIFYING.name(), JobStatus.VERIFYING.name(),
                    JobStatus.GENERATING_COVER.name(), JobStatus.SAVING.name()
            );
            List<SmartUploadJobEntity> interrupted = jobRepository.findByStatusIn(inProgressStatuses);
            if (interrupted.isEmpty()) return;
            log.info("Smart Upload Recovery: found {} interrupted job(s) after server restart", interrupted.size());
            for (SmartUploadJobEntity job : interrupted) {
                if (job.getStagedFilePath() != null && Files.exists(Paths.get(job.getStagedFilePath()))
                        && job.getRetryCount() < job.getMaxRetries()) {
                    job.setStatus(JobStatus.QUEUED.name());
                    job.setCurrentStage(JobStatus.QUEUED.name());
                    job.setStageLabel("Đang khôi phục tác vụ sau khi máy chủ khởi động lại");
                    job.setRetryCount(job.getRetryCount() + 1);
                    jobRepository.save(job);
                    boolean isAdmin = isOwnerAdmin(job.getOwnerId());
                    workerPool.submit(() -> executePipeline(job.getJobId(), isAdmin, false));
                } else {
                    job.setStatus(JobStatus.FAILED.name());
                    job.setErrorCode("INTERRUPTED_RESTART");
                    job.setErrorMessage("Tác vụ bị gián đoạn khi máy chủ khởi động lại. Vui lòng tải lên lại tệp để thử lại.");
                    jobRepository.save(job);
                }
            }
        } catch (Exception ex) {
            log.debug("Smart Upload startup recovery skipped: {}", ex.getMessage());
        }
    }

    /**
     * Khởi tạo một batch đăng tải (1 hoặc nhiều tệp PDF), hỗ trợ idempotency key và 3 chế độ.
     */
    public SmartUploadBatchView startBatch(long ownerId,
                                           boolean isAdmin,
                                           List<MultipartFile> files,
                                           UploadMode uploadMode,
                                           AnalysisMode analysisMode,
                                           String idempotencyKey) {
        if (files == null || files.isEmpty()) {
            throw new AssistantFailure(400, "EMPTY_BATCH", "Vui lòng chọn ít nhất một tệp PDF để tải lên.");
        }
        if (files.size() > MAX_BATCH_FILES) {
            throw new AssistantFailure(400, "BATCH_TOO_LARGE",
                    "Mỗi đợt tải hàng loạt hỗ trợ tối đa " + MAX_BATCH_FILES + " tệp PDF.");
        }

        UploadMode safeUploadMode = uploadMode != null ? uploadMode : UploadMode.AI_ASSISTED;
        AnalysisMode safeAnalysisMode = analysisMode != null ? analysisMode : AnalysisMode.STANDARD;

        // Idempotency check cho single-file request
        if (files.size() == 1 && idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<SmartUploadJobEntity> existing = jobRepository.findByOwnerIdAndIdempotencyKey(ownerId, idempotencyKey.trim());
            if (existing.isPresent()) {
                SmartUploadJobEntity job = existing.get();
                if (job.getBatchId() != null) {
                    return getBatch(ownerId, job.getBatchId());
                }
                return new SmartUploadBatchView(
                        job.getJobId(), job.getUploadMode(), job.getAnalysisMode(),
                        1, JobStatus.COMPLETED.name().equals(job.getStatus()) || JobStatus.PENDING_REVIEW.name().equals(job.getStatus()) ? 1 : 0,
                        JobStatus.FAILED.name().equals(job.getStatus()) ? 1 : 0,
                        JobStatus.CANCELLED.name().equals(job.getStatus()) ? 1 : 0,
                        job.getStatus(), List.of(toJobView(job)),
                        toInstant(job.getCreatedAt()), toInstant(job.getUpdatedAt())
                );
            }
        }

        try {
            Files.createDirectories(stagingRoot);
        } catch (IOException ex) {
            throw new AssistantFailure(500, "STAGING_DIR_ERROR", "Không thể khởi tạo thư mục tạm để xử lý tệp.");
        }

        String batchId = "batch-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        SmartUploadBatchEntity batch = new SmartUploadBatchEntity();
        batch.setBatchId(batchId);
        batch.setOwnerId(ownerId);
        batch.setUploadMode(safeUploadMode.name());
        batch.setAnalysisMode(safeAnalysisMode.name());
        batch.setTotalFiles(files.size());
        batch.setStatus(JobStatus.QUEUED.name());
        batchRepository.save(batch);

        List<SmartUploadJobEntity> createdJobs = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            MultipartFile mf = files.get(i);
            String jobId = "job-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            SmartUploadJobEntity job = new SmartUploadJobEntity();
            job.setJobId(jobId);
            job.setBatchId(batchId);
            job.setOwnerId(ownerId);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                job.setIdempotencyKey(files.size() == 1 ? idempotencyKey.trim() : idempotencyKey.trim() + "#" + i);
            }
            job.setUploadMode(safeUploadMode.name());
            job.setAnalysisMode(safeAnalysisMode.name());
            job.setFileName(mf != null && mf.getOriginalFilename() != null ? truncate(mf.getOriginalFilename(), 250) : "document.pdf");
            job.setMimeType(mf != null ? mf.getContentType() : null);
            job.setFileSizeBytes(mf != null ? Math.max(0L, mf.getSize()) : 0L);

            try {
                StagedPdf staged = extractionService.stageAndValidate(mf);
                Path persistentStage = stagingRoot.resolve(jobId + ".pdf").normalize();
                if (!persistentStage.startsWith(stagingRoot)) {
                    throw new AssistantFailure(400, "INVALID_PATH", "Đường dẫn tệp tạm không hợp lệ.");
                }
                Files.move(staged.tempPath(), persistentStage, StandardCopyOption.REPLACE_EXISTING);
                job.setFileName(staged.fileName());
                job.setFileSizeBytes(staged.sizeBytes());
                job.setFileSha256(staged.sha256());
                job.setStagedFilePath(persistentStage.toString());
                job.setStatus(JobStatus.QUEUED.name());
                job.setCurrentStage(JobStatus.QUEUED.name());
                job.setStageLabel(JobStatus.QUEUED.label());
                job.setStagesJson(serializeQuietly(List.of(
                        new StageRecord("VALIDATING", "Kiểm tra định dạng & SHA-256", "COMPLETED",
                                Instant.now().toString(), Instant.now().toString(), 0L,
                                "Tệp PDF hợp lệ (" + formatSize(staged.sizeBytes()) + ")", null)
                )));
                jobRepository.save(job);
                createdJobs.add(job);
                workerPool.submit(() -> executePipeline(jobId, isAdmin, false));
            } catch (AssistantFailure af) {
                // Một tệp lỗi KHÔNG làm thất bại toàn bộ batch
                job.setStatus(JobStatus.FAILED.name());
                job.setCurrentStage("VALIDATING");
                job.setStageLabel("Kiểm tra tệp thất bại");
                job.setErrorCode(af.code);
                job.setErrorMessage(truncate(af.getMessage(), 580));
                job.setStagesJson(serializeQuietly(List.of(
                        new StageRecord("VALIDATING", "Kiểm tra định dạng tệp", "FAILED",
                                Instant.now().toString(), Instant.now().toString(), 0L, null, af.getMessage())
                )));
                jobRepository.save(job);
                createdJobs.add(job);
            } catch (Exception ex) {
                job.setStatus(JobStatus.FAILED.name());
                job.setCurrentStage("VALIDATING");
                job.setStageLabel("Không thể tiếp nhận tệp");
                job.setErrorCode("STAGE_ERROR");
                job.setErrorMessage("Không thể lưu tệp tạm để xử lý.");
                jobRepository.save(job);
                createdJobs.add(job);
            }
        }

        refreshBatchCounters(batchId);
        return getBatch(ownerId, batchId);
    }

    public SmartUploadBatchView getBatch(long ownerId, String batchId) {
        SmartUploadBatchEntity batch = batchRepository.findByBatchIdAndOwnerId(batchId, ownerId)
                .orElseThrow(() -> new AssistantFailure(404, "BATCH_NOT_FOUND", "Không tìm thấy đợt tải lên."));
        List<SmartUploadJobView> jobs = jobRepository.findByBatchIdOrderByCreatedAtAsc(batchId).stream()
                .map(this::toJobView)
                .toList();
        return new SmartUploadBatchView(
                batch.getBatchId(), batch.getUploadMode(), batch.getAnalysisMode(),
                batch.getTotalFiles(), batch.getCompletedFiles(), batch.getFailedFiles(), batch.getCancelledFiles(),
                batch.getStatus(), jobs, toInstant(batch.getCreatedAt()), toInstant(batch.getUpdatedAt())
        );
    }

    public SmartUploadJobView getJob(long ownerId, String jobId) {
        SmartUploadJobEntity job = jobRepository.findByJobIdAndOwnerId(jobId, ownerId)
                .orElseThrow(() -> new AssistantFailure(404, "JOB_NOT_FOUND", "Không tìm thấy tác vụ xử lý tài liệu."));
        return toJobView(job);
    }

    public List<SmartUploadJobView> listRecentJobs(long ownerId) {
        return jobRepository.findTop30ByOwnerIdOrderByCreatedAtDesc(ownerId).stream()
                .map(this::toJobView)
                .toList();
    }

    public SseEmitter subscribeJob(long ownerId, String jobId) {
        SmartUploadJobView current = getJob(ownerId, jobId);
        SseEmitter emitter = new SseEmitter(180_000L);
        CopyOnWriteArrayList<SseEmitter> list = jobEmitters.computeIfAbsent(jobId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable cleanup = () -> list.remove(emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> { cleanup.run(); emitter.complete(); });
        emitter.onError(e -> cleanup.run());
        try {
            emitter.send(SseEmitter.event().name("progress").data(current));
            if (JobStatus.valueOf(current.status()).isTerminal()) {
                emitter.complete();
            }
        } catch (Exception ex) {
            cleanup.run();
        }
        return emitter;
    }

    public SmartUploadJobView cancelJob(long ownerId, String jobId) {
        SmartUploadJobEntity job = jobRepository.findByJobIdAndOwnerId(jobId, ownerId)
                .orElseThrow(() -> new AssistantFailure(404, "JOB_NOT_FOUND", "Không tìm thấy tác vụ."));
        cancelledJobs.add(jobId);
        if (!JobStatus.COMPLETED.name().equals(job.getStatus()) && !JobStatus.PENDING_REVIEW.name().equals(job.getStatus())) {
            job.setStatus(JobStatus.CANCELLED.name());
            job.setStageLabel(JobStatus.CANCELLED.label());
            job.setCompletedAt(LocalDateTime.now());
            jobRepository.save(job);
            cleanupStagedFileQuietly(job.getStagedFilePath());
            refreshBatchCounters(job.getBatchId());
            broadcast(job);
        }
        return toJobView(job);
    }

    public SmartUploadJobView retryJob(long ownerId, boolean isAdmin, String jobId, boolean forceRefresh) {
        SmartUploadJobEntity job = jobRepository.findByJobIdAndOwnerId(jobId, ownerId)
                .orElseThrow(() -> new AssistantFailure(404, "JOB_NOT_FOUND", "Không tìm thấy tác vụ."));
        if (job.getStagedFilePath() == null || !Files.exists(Paths.get(job.getStagedFilePath()))) {
            throw new AssistantFailure(410, "STAGED_FILE_EXPIRED",
                    "Tệp tạm đã hết hạn hoặc đã được dọn dẹp. Vui lòng chọn lại tệp PDF.");
        }
        cancelledJobs.remove(jobId);
        job.setRetryCount(job.getRetryCount() + 1);
        job.setStatus(JobStatus.QUEUED.name());
        job.setCurrentStage(JobStatus.QUEUED.name());
        job.setStageLabel("Đang xếp hàng thử lại (lần " + job.getRetryCount() + ")");
        job.setErrorCode(null);
        job.setErrorMessage(null);
        jobRepository.save(job);
        refreshBatchCounters(job.getBatchId());
        broadcast(job);
        workerPool.submit(() -> executePipeline(jobId, isAdmin, forceRefresh));
        return toJobView(job);
    }

    /**
     * Xác nhận thông tin (từ chế độ AI-Assisted hoặc NEEDS_CONFIRMATION) để lưu hồ sơ tài liệu và gửi kiểm duyệt.
     * Tuyệt đối KHÔNG tự công bố (PUBLISHED) — luôn tạo ở trạng thái SUBMITTED (chờ kiểm duyệt) hoặc DRAFT.
     */
    @Transactional
    public SmartUploadJobView confirmAndSave(long ownerId, boolean isAdmin, String jobId, ConfirmUploadRequest req) {
        SmartUploadJobEntity job = jobRepository.findByJobIdAndOwnerId(jobId, ownerId)
                .orElseThrow(() -> new AssistantFailure(404, "JOB_NOT_FOUND", "Không tìm thấy tác vụ."));
        if (job.getDocumentId() != null) {
            return toJobView(job); // Idempotent: đã lưu hồ sơ rồi
        }
        if (job.getStagedFilePath() == null || !Files.exists(Paths.get(job.getStagedFilePath()))) {
            throw new AssistantFailure(410, "STAGED_FILE_EXPIRED",
                    "Tệp tạm không còn tồn tại. Vui lòng tải lại tệp PDF.");
        }

        EnrichedMetadata existingMeta = deserialize(job.getMetadataJson(), EnrichedMetadata.class);
        Long targetDeptId = req != null && req.departmentId() != null
                ? req.departmentId()
                : (job.getProposedDepartmentId() != null ? job.getProposedDepartmentId()
                    : (existingMeta != null ? existingMeta.departmentId() : null));

        // Kiểm tra nghiêm ngặt 4 chuyên ngành hợp lệ
        Department dept = resolveValidDepartmentOrThrow(targetDeptId);

        DuplicateReport dup = deserialize(job.getDuplicateReportJson(), DuplicateReport.class);
        if (dup != null && "BLOCKING".equals(dup.highestSeverity()) && (req == null || !Boolean.TRUE.equals(req.acknowledgeDuplicate()))) {
            throw new AssistantFailure(409, "DUPLICATE_CONFIRMATION_REQUIRED",
                    "Phát hiện tệp trùng lặp hoàn toàn với tài liệu đã tồn tại. Hãy xác nhận nếu bạn vẫn muốn gửi kiểm duyệt.");
        }

        Document saved = persistDocumentAndReport(job, existingMeta, req, dept,
                req == null || !Boolean.FALSE.equals(req.submitForReview()));

        job.setDocumentId(saved.getId());
        job.setProposedDepartmentId(dept.getId());
        job.setProposedMajorName(dept.getName());
        boolean submitted = saved.getStatus() == DocumentStatus.SUBMITTED;
        job.setStatus(submitted ? JobStatus.PENDING_REVIEW.name() : JobStatus.COMPLETED.name());
        job.setCurrentStage(submitted ? "PENDING_REVIEW" : "SAVING");
        job.setStageLabel(submitted ? "Đã lưu hồ sơ và gửi kiểm duyệt (#" + saved.getId() + ")" : "Đã lưu bản nháp (#" + saved.getId() + ")");
        job.setCompletedAt(LocalDateTime.now());
        appendStage(job, new StageRecord("SAVING", "Lưu hồ sơ & gửi kiểm duyệt", "COMPLETED",
                Instant.now().toString(), Instant.now().toString(), 0L,
                "Đã tạo hồ sơ tài liệu #" + saved.getId() + " (" + saved.getStatus().name() + ")", null));
        jobRepository.save(job);
        cleanupStagedFileQuietly(job.getStagedFilePath());
        refreshBatchCounters(job.getBatchId());
        broadcast(job);
        return toJobView(job);
    }

    /**
     * Lấy báo cáo phân tích AI đã lưu để hiển thị trong AI Review Assistant trên trang kiểm duyệt (/reviews/{id}).
     */
    public Optional<Map<String, Object>> getDocumentIngestionReportForReview(long documentId) {
        return reportRepository.findByDocumentId(documentId).map(r -> {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("documentId", r.getDocumentId());
            map.put("jobId", r.getJobId());
            map.put("analysisMode", r.getAnalysisMode());
            map.put("totalPages", r.getTotalPages());
            map.put("extractedChunkCount", r.getExtractedChunkCount());
            map.put("analyzedChunkCount", r.getAnalyzedChunkCount());
            map.put("ocrUsed", r.isOcrUsed());
            map.put("extractionQuality", r.getExtractionQuality());
            map.put("proposedMajorName", r.getProposedMajorName());
            map.put("proposedDepartmentId", r.getProposedDepartmentId());
            map.put("summary", r.getSummaryText());
            map.put("coreKnowledge", deserializeList(r.getCoreKnowledgeJson()));
            map.put("prerequisites", r.getPrerequisitesText());
            map.put("targetAudience", r.getTargetAudienceText());
            map.put("learningOutcomes", r.getLearningOutcomesText());
            map.put("tableOfContents", deserializeList(r.getTocJson()));
            map.put("verification", deserializeMap(r.getVerificationJson()));
            map.put("duplicateReport", deserialize(r.getDuplicateReportJson(), DuplicateReport.class));
            map.put("warnings", deserializeList(r.getWarningsJson()));
            map.put("missingFields", deserializeList(r.getMissingFieldsJson()));
            map.put("createdAt", toInstant(r.getCreatedAt()));
            return map;
        });
    }

    // ---- Pipeline Worker ----

    private void executePipeline(String jobId, boolean isAdmin, boolean forceRefresh) {
        SmartUploadJobEntity job = jobRepository.findById(jobId).orElse(null);
        if (job == null || cancelledJobs.contains(jobId)) return;

        List<StageRecord> stages = new ArrayList<>(deserializeStages(job.getStagesJson()));
        try {
            job.setStartedAt(LocalDateTime.now());
            Path stagedPath = Paths.get(job.getStagedFilePath());
            StagedPdf staged = new StagedPdf(stagedPath, job.getFileName(), job.getFileSizeBytes(), job.getFileSha256());

            // Stage: EXTRACTING + ANALYZING (Adaptive Chunk Sampling + AI Metadata + Stage Cache)
            checkCancelled(jobId);
            Instant tExtract = Instant.now();
            updateJobProgress(job, JobStatus.EXTRACTING, "Đang đọc PDF, trích xuất văn bản & kiểm tra OCR", stages);

            AnalysisMode analysisMode = AnalysisMode.parse(job.getAnalysisMode());
            AiMetadataGenerationService.AdaptiveAnalysisBundle bundle =
                    metadataGenerationService.analyzeStagedPdfAdaptive(job.getOwnerId(), staged, analysisMode, forceRefresh);

            ExtractionResult extracted = bundle.extraction();
            ChunkSelectionResult selection = bundle.selection();
            AiMetadataResponse aiMeta = bundle.metadata();

            long extractMs = Math.max(1L, Instant.now().toEpochMilli() - tExtract.toEpochMilli());
            boolean ocrUsed = extracted.partialExtraction()
                    || (aiMeta.warnings() != null && aiMeta.warnings().stream().anyMatch(w -> w.toLowerCase(Locale.ROOT).contains("ocr")));
            job.setTotalPages(extracted.totalPages());
            job.setExtractedChunkCount(extracted.chunks().size());
            job.setAnalyzedChunkCount(selection.selectedChunkCount());
            job.setOcrUsed(ocrUsed);
            if (aiMeta.usage() != null) {
                job.setOpenaiCalls(bundle.cacheHit() ? 0 : 1);
                job.setInputTokens(aiMeta.usage().inputTokens() != null ? aiMeta.usage().inputTokens() : 0);
                job.setOutputTokens(aiMeta.usage().outputTokens() != null ? aiMeta.usage().outputTokens() : 0);
                job.setEstimatedCostUsd(aiMeta.usage().estimatedCostUsd());
                job.setCacheHit(bundle.cacheHit());
            }
            stages.add(new StageRecord("EXTRACTING", "Trích xuất văn bản & chọn chunk (" + analysisMode.name() + ")", "COMPLETED",
                    tExtract.toString(), Instant.now().toString(), extractMs,
                    extracted.totalPages() + " trang · " + extracted.chunks().size() + " chunk trích xuất · "
                            + selection.selectedChunkCount() + " chunk AI phân tích"
                            + (bundle.cacheHit() ? " (Cache Hit)" : ""), null));

            // Stage: DUPLICATE_CHECK (4-layer)
            checkCancelled(jobId);
            Instant tDup = Instant.now();
            updateJobProgress(job, JobStatus.ANALYZING, "Đang kiểm tra trùng lặp đa tầng (SHA-256, Text Hash, SimHash)", stages);
            String fullText = extracted.chunks().stream()
                    .map(Chunk::content)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining("\n"));
            String textHash = duplicateService.computeNormalizedTextHash(fullText);
            Long simhash = duplicateService.computeSimHash64(fullText);
            job.setNormalizedTextHash(textHash);
            job.setSimhash64(simhash);

            DuplicateReport dupReport = duplicateService.inspect(
                    job.getOwnerId(), isAdmin, job.getFileSha256(), textHash, simhash,
                    aiMeta.title(), aiMeta.keywords(), null);
            job.setDuplicateReportJson(serializeQuietly(dupReport));
            stages.add(new StageRecord("DUPLICATE_CHECK", "Kiểm tra trùng lặp đa tầng", "COMPLETED",
                    tDup.toString(), Instant.now().toString(),
                    Math.max(1L, Instant.now().toEpochMilli() - tDup.toEpochMilli()),
                    dupReport.hasDuplicate()
                            ? "Phát hiện " + dupReport.matches().size() + " kết quả tương đồng (" + dupReport.highestSeverity() + ")"
                            : "Không phát hiện tài liệu trùng lặp", null));

            // Stage: CLASSIFYING (Strict 4 majors)
            checkCancelled(jobId);
            Instant tClass = Instant.now();
            updateJobProgress(job, JobStatus.CLASSIFYING, "Đang phân loại chuyên ngành trong 4 chuyên ngành chuẩn", stages);
            List<Department> activeDepts = MajorClassificationService.filterAllowedActiveDepartments(departmentRepository.findAll());
            MajorClassificationService.ClassificationResult cls = majorClassificationService.resolveDepartment(
                    aiMeta.departmentName(), aiMeta.departmentId(), aiMeta.title(), fullText, null, activeDepts);
            if (cls.matched()) {
                job.setProposedDepartmentId(cls.department().getId());
                job.setProposedMajorName(cls.department().getName());
            } else {
                job.setProposedDepartmentId(null);
                job.setProposedMajorName(null);
            }
            stages.add(new StageRecord("CLASSIFYING", "Phân loại chuyên ngành", cls.matched() ? "COMPLETED" : "COMPLETED",
                    tClass.toString(), Instant.now().toString(),
                    Math.max(1L, Instant.now().toEpochMilli() - tClass.toEpochMilli()),
                    cls.matched() ? "Đề xuất: " + cls.department().getName() : "Cần người dùng xác nhận chuyên ngành (" + cls.reason() + ")", null));

            // Stage: VERIFYING (Metadata Verification & Grounded Evidence)
            checkCancelled(jobId);
            Instant tVer = Instant.now();
            updateJobProgress(job, JobStatus.VERIFYING, "Đang kiểm chứng metadata & đối chiếu dẫn chứng trang PDF", stages);
            MetadataVerificationService.VerificationOutput verOut = verificationService.verifyAndEnrich(aiMeta, extracted.chunks(), fullText);
            EnrichedMetadata enriched = verOut.enrichedMetadata();
            // Đồng bộ lại departmentId/Name theo kết quả MajorClassificationService nghiêm ngặt
            if (cls.matched()) {
                Department d = cls.department();
                enriched = new EnrichedMetadata(
                        enriched.title(), enriched.authors(), enriched.description(), enriched.academicSummary(),
                        enriched.keywords(), enriched.categoryId(), enriched.categoryName(),
                        d.getFaculty() != null ? d.getFaculty().getId() : enriched.facultyId(),
                        d.getFaculty() != null ? d.getFaculty().getName() : enriched.facultyName(),
                        d.getId(), d.getName(),
                        enriched.materialType(), enriched.academicLevel(), enriched.language(), enriched.licenseType(),
                        enriched.publicationYear(), enriched.publisher(), enriched.doi(), enriched.isbn(),
                        enriched.coreKnowledge(), enriched.prerequisites(), enriched.targetAudience(),
                        enriched.learningOutcomes(), enriched.tableOfContents(),
                        enriched.warnings(), enriched.missingFields()
                );
            }
            job.setMetadataJson(serializeQuietly(enriched));
            job.setVerificationJson(serializeQuietly(verOut.verificationMap()));
            stages.add(new StageRecord("VERIFYING", "Kiểm chứng metadata & dẫn chứng", "COMPLETED",
                    tVer.toString(), Instant.now().toString(),
                    Math.max(1L, Instant.now().toEpochMilli() - tVer.toEpochMilli()),
                    "Đã kiểm chứng " + verOut.verificationMap().size() + " trường thông tin", null));

            // Decision by UploadMode
            UploadMode mode = UploadMode.parse(job.getUploadMode());
            if (mode == UploadMode.AUTONOMOUS) {
                boolean blockingDup = dupReport.hasDuplicate() && "BLOCKING".equals(dupReport.highestSeverity());
                boolean majorMissing = !cls.matched();
                if (blockingDup || majorMissing) {
                    job.setStatus(JobStatus.NEEDS_CONFIRMATION.name());
                    job.setCurrentStage(JobStatus.NEEDS_CONFIRMATION.name());
                    job.setStageLabel(majorMissing
                            ? "Cần xác nhận chuyên ngành (ngoài 4 chuyên ngành chuẩn hoặc chưa đủ căn cứ)"
                            : "Cần xác nhận do phát hiện tài liệu trùng lặp");
                    job.setStagesJson(serializeQuietly(stages));
                    job.setCompletedAt(LocalDateTime.now());
                    jobRepository.save(job);
                } else {
                    Instant tSave = Instant.now();
                    updateJobProgress(job, JobStatus.SAVING, "Đang tạo ảnh bìa, lưu hồ sơ & gửi kiểm duyệt", stages);
                    Document saved = persistDocumentAndReport(job, enriched, null, cls.department(), true);
                    job.setDocumentId(saved.getId());
                    stages.add(new StageRecord("SAVING", "Tạo ảnh bìa, lưu hồ sơ & gửi kiểm duyệt", "COMPLETED",
                            tSave.toString(), Instant.now().toString(),
                            Math.max(1L, Instant.now().toEpochMilli() - tSave.toEpochMilli()),
                            "Đã tạo hồ sơ #" + saved.getId() + " ở trạng thái Chờ kiểm duyệt (SUBMITTED)", null));
                    job.setStatus(JobStatus.PENDING_REVIEW.name());
                    job.setCurrentStage(JobStatus.PENDING_REVIEW.name());
                    job.setStageLabel("Đã tự động biên mục & gửi kiểm duyệt (#" + saved.getId() + ")");
                    job.setStagesJson(serializeQuietly(stages));
                    job.setCompletedAt(LocalDateTime.now());
                    jobRepository.save(job);
                    cleanupStagedFileQuietly(job.getStagedFilePath());
                }
            } else {
                // AI_ASSISTED (hoặc MANUAL kèm phân tích): trả kết quả để người dùng xem & xác nhận
                job.setStatus(JobStatus.COMPLETED.name());
                job.setCurrentStage(JobStatus.COMPLETED.name());
                job.setStageLabel("Hoàn tất phân tích — sẵn sàng áp dụng và gửi kiểm duyệt");
                job.setStagesJson(serializeQuietly(stages));
                job.setCompletedAt(LocalDateTime.now());
                jobRepository.save(job);
            }

            refreshBatchCounters(job.getBatchId());
            broadcast(job);
        } catch (AssistantFailure af) {
            if ("JOB_CANCELLED".equals(af.code) || cancelledJobs.contains(jobId)) {
                job.setStatus(JobStatus.CANCELLED.name());
                job.setStageLabel(JobStatus.CANCELLED.label());
            } else {
                job.setStatus(JobStatus.FAILED.name());
                job.setErrorCode(af.code);
                job.setErrorMessage(truncate(af.getMessage(), 580));
                job.setStageLabel("Thất bại: " + truncate(af.getMessage(), 120));
                stages.add(new StageRecord(job.getCurrentStage(), "Lỗi xử lý", "FAILED",
                        Instant.now().toString(), Instant.now().toString(), 0L, null, af.getMessage()));
                job.setStagesJson(serializeQuietly(stages));
            }
            job.setCompletedAt(LocalDateTime.now());
            jobRepository.save(job);
            refreshBatchCounters(job.getBatchId());
            broadcast(job);
        } catch (Exception ex) {
            log.warn("Smart upload job failed: jobId={} error={}", jobId, ex.getMessage());
            job.setStatus(JobStatus.FAILED.name());
            job.setErrorCode("PIPELINE_ERROR");
            job.setErrorMessage("Đã xảy ra lỗi khi phân tích tệp PDF. Bạn có thể bấm Thử lại hoặc chuyển sang nhập thủ công.");
            job.setStageLabel("Xử lý thất bại");
            stages.add(new StageRecord(job.getCurrentStage(), "Lỗi hệ thống", "FAILED",
                    Instant.now().toString(), Instant.now().toString(), 0L, null, ex.getMessage()));
            job.setStagesJson(serializeQuietly(stages));
            job.setCompletedAt(LocalDateTime.now());
            jobRepository.save(job);
            refreshBatchCounters(job.getBatchId());
            broadcast(job);
        }
    }

    private Document persistDocumentAndReport(SmartUploadJobEntity job,
                                              EnrichedMetadata meta,
                                              ConfirmUploadRequest override,
                                              Department dept,
                                              boolean submitForReview) {
        User owner = userRepository.findById(job.getOwnerId())
                .orElseThrow(() -> new AssistantFailure(404, "USER_NOT_FOUND", "Không tìm thấy tài khoản người tải lên."));

        Path stagedPath = Paths.get(job.getStagedFilePath());
        String storedFileName = fileStorageService.store(new StagedPathMultipartFile(stagedPath, job.getFileName(), "application/pdf"));

        String title = firstNonBlank(override != null ? override.title() : null,
                meta != null ? meta.title() : null,
                stripExt(job.getFileName()));
        String authors = firstNonBlank(override != null ? override.authors() : null,
                meta != null ? meta.authors() : null,
                owner.getFullName());
        String description = firstNonBlank(override != null ? override.description() : null,
                meta != null ? meta.description() : null,
                "Học liệu chuyên ngành " + dept.getName() + ".");
        String summary = firstNonBlank(override != null ? override.academicSummary() : null,
                meta != null ? meta.academicSummary() : null,
                description);
        String keywords = firstNonBlank(override != null ? override.keywords() : null,
                meta != null ? meta.keywords() : null,
                dept.getName());

        Long catId = override != null && override.categoryId() != null
                ? override.categoryId()
                : (meta != null ? meta.categoryId() : null);
        Category category = catId != null ? categoryRepository.findById(catId).orElse(null) : null;
        if (category == null) {
            List<Category> cats = categoryRepository.findAll();
            category = cats.isEmpty() ? null : cats.get(0);
        }

        Document doc = new Document();
        doc.setTitle(truncate(title, 255));
        doc.setAuthorName(truncate(authors, 255));
        doc.setDescription(description);
        doc.setSummary(summary);
        doc.setKeywords(truncate(keywords, 980));
        doc.setCategory(category);
        doc.setDepartment(dept);
        doc.setLanguageCode(parseLanguage(override != null ? override.language() : (meta != null ? meta.language() : "vi")));
        doc.setLearningResourceType(parseEnum(LearningResourceType.class,
                override != null ? override.materialType() : (meta != null ? meta.materialType() : null),
                LearningResourceType.OTHER));
        doc.setEducationLevel(parseEnum(EducationLevel.class,
                override != null ? override.academicLevel() : (meta != null ? meta.academicLevel() : null),
                EducationLevel.ALL_LEVELS));
        doc.setLicenseType(parseEnum(LicenseType.class,
                override != null ? override.licenseType() : (meta != null ? meta.licenseType() : null),
                LicenseType.ALL_RIGHTS_RESERVED));
        doc.setFileName(job.getFileName());
        doc.setFilePath(storedFileName);
        doc.setFileType("application/pdf");
        doc.setFileSize(job.getFileSizeBytes());
        doc.setCreatedBy(owner);
        // Bảo mật: KHÔNG bao giờ tự công bố (PUBLISHED) từ luồng AI upload — luôn gửi kiểm duyệt (SUBMITTED) hoặc DRAFT
        doc.setStatus(submitForReview ? DocumentStatus.SUBMITTED : DocumentStatus.DRAFT);
        if (submitForReview) {
            doc.setSubmittedAt(LocalDateTime.now());
        }
        Document saved = documentRepository.save(doc);

        // Tạo bản ghi phiên bản đầu tiên v1
        DocumentVersion ver = new DocumentVersion();
        ver.setDocument(saved);
        ver.setVersionNumber(1);
        ver.setFileName(saved.getFileName());
        ver.setFilePath(saved.getFilePath());
        ver.setFileType(saved.getFileType());
        ver.setFileSize(saved.getFileSize());
        ver.setChangeNote("Tải lên qua EduRepo AI Smart Upload (" + job.getUploadMode() + ")");
        ver.setCurrentVersion(true);
        ver.setCreatedBy(owner);
        versionRepository.save(ver);

        // Tự động tạo ảnh bìa từ trang 1 PDF (tái sử dụng DocumentCoverService)
        if (coverService != null) {
            coverService.enqueue(saved.getFilePath(), saved.getFileType());
        }

        // Lưu AI Ingestion Report phục vụ AI Review Assistant trên trang /reviews/{id}
        DocumentIngestionReportEntity report = reportRepository.findByDocumentId(saved.getId())
                .orElseGet(DocumentIngestionReportEntity::new);
        report.setDocumentId(saved.getId());
        report.setJobId(job.getJobId());
        report.setOwnerId(owner.getId());
        report.setFileSha256(job.getFileSha256());
        report.setNormalizedTextHash(job.getNormalizedTextHash());
        report.setSimhash64(job.getSimhash64());
        report.setAnalysisMode(job.getAnalysisMode());
        report.setTotalPages(job.getTotalPages());
        report.setExtractedChunkCount(job.getExtractedChunkCount());
        report.setAnalyzedChunkCount(job.getAnalyzedChunkCount());
        report.setOcrUsed(job.isOcrUsed());
        report.setExtractionQuality(job.isOcrUsed() ? "OCR_EXTRACTED" : (job.getExtractedChunkCount() >= 3 ? "GOOD" : "LIMITED"));
        report.setProposedMajorName(dept.getName());
        report.setProposedDepartmentId(dept.getId());
        report.setSummaryText(meta != null ? meta.academicSummary() : summary);
        report.setCoreKnowledgeJson(serializeQuietly(meta != null ? meta.coreKnowledge() : List.of()));
        report.setPrerequisitesText(meta != null ? meta.prerequisites() : null);
        report.setTargetAudienceText(meta != null ? meta.targetAudience() : null);
        report.setLearningOutcomesText(meta != null ? meta.learningOutcomes() : null);
        report.setTocJson(serializeQuietly(meta != null ? meta.tableOfContents() : List.of()));
        report.setVerificationJson(job.getVerificationJson());
        report.setDuplicateReportJson(job.getDuplicateReportJson());
        report.setWarningsJson(serializeQuietly(meta != null ? meta.warnings() : List.of()));
        report.setMissingFieldsJson(serializeQuietly(meta != null ? meta.missingFields() : List.of()));
        reportRepository.save(report);

        if (auditLogService != null) {
            auditLogService.record(AuditAction.DOCUMENT_CREATED, AuditTargetType.DOCUMENT, saved.getId(),
                    saved.getTitle(), "Smart Upload (" + job.getUploadMode() + " / " + job.getAnalysisMode() + ")",
                    AuditResult.SUCCESS);
        }
        return saved;
    }

    private Department resolveValidDepartmentOrThrow(Long departmentId) {
        if (departmentId == null) {
            throw new AssistantFailure(422, "MAJOR_REQUIRED",
                    "Vui lòng chọn đúng 1 trong 4 chuyên ngành hợp lệ (Công nghệ phần mềm, Trí tuệ nhân tạo, Khoa học máy tính, Ngôn ngữ Anh).");
        }
        Department dept = departmentRepository.findById(departmentId).orElse(null);
        if (dept == null || !dept.isActive() || !MajorClassificationService.isAllowedMajorName(dept.getName())) {
            throw new AssistantFailure(422, "INVALID_MAJOR",
                    "Chuyên ngành không thuộc 4 chuyên ngành đang hoạt động của hệ thống.");
        }
        return dept;
    }

    private void updateJobProgress(SmartUploadJobEntity job, JobStatus status, String label, List<StageRecord> stages) {
        job.setStatus(status.name());
        job.setCurrentStage(status.name());
        job.setStageLabel(label);
        job.setStagesJson(serializeQuietly(stages));
        jobRepository.save(job);
        broadcast(job);
    }

    private void appendStage(SmartUploadJobEntity job, StageRecord rec) {
        List<StageRecord> stages = new ArrayList<>(deserializeStages(job.getStagesJson()));
        stages.add(rec);
        job.setStagesJson(serializeQuietly(stages));
    }

    private void broadcast(SmartUploadJobEntity job) {
        CopyOnWriteArrayList<SseEmitter> list = jobEmitters.get(job.getJobId());
        if (list == null || list.isEmpty()) return;
        SmartUploadJobView view = toJobView(job);
        boolean terminal = JobStatus.valueOf(job.getStatus()).isTerminal();
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("progress").data(view));
                if (terminal) {
                    emitter.complete();
                    list.remove(emitter);
                }
            } catch (Exception ex) {
                list.remove(emitter);
            }
        }
    }

    private void refreshBatchCounters(String batchId) {
        if (batchId == null || batchId.isBlank()) return;
        batchRepository.findById(batchId).ifPresent(batch -> {
            List<SmartUploadJobEntity> jobs = jobRepository.findByBatchIdOrderByCreatedAtAsc(batchId);
            int done = 0, failed = 0, cancelled = 0, needsConfirm = 0;
            for (SmartUploadJobEntity j : jobs) {
                String st = j.getStatus();
                if (JobStatus.COMPLETED.name().equals(st) || JobStatus.PENDING_REVIEW.name().equals(st)) done++;
                else if (JobStatus.FAILED.name().equals(st)) failed++;
                else if (JobStatus.CANCELLED.name().equals(st)) cancelled++;
                else if (JobStatus.NEEDS_CONFIRMATION.name().equals(st)) needsConfirm++;
            }
            batch.setTotalFiles(jobs.size());
            batch.setCompletedFiles(done);
            batch.setFailedFiles(failed);
            batch.setCancelledFiles(cancelled);
            if (done + failed + cancelled + needsConfirm >= jobs.size() && !jobs.isEmpty()) {
                if (needsConfirm > 0) batch.setStatus(JobStatus.NEEDS_CONFIRMATION.name());
                else if (failed == jobs.size()) batch.setStatus(JobStatus.FAILED.name());
                else if (cancelled == jobs.size()) batch.setStatus(JobStatus.CANCELLED.name());
                else batch.setStatus(JobStatus.COMPLETED.name());
            } else {
                batch.setStatus("PROCESSING");
            }
            batchRepository.save(batch);
        });
    }

    private void checkCancelled(String jobId) {
        if (cancelledJobs.contains(jobId) || Thread.currentThread().isInterrupted()) {
            throw new AssistantFailure(499, "JOB_CANCELLED", "Tác vụ đã bị hủy bởi người dùng.");
        }
    }

    private boolean isOwnerAdmin(Long ownerId) {
        if (ownerId == null) return false;
        return userRepository.findById(ownerId)
                .map(u -> u.getRoles() != null && u.getRoles().stream()
                        .anyMatch(r -> r.getName() != null
                                && ("ADMIN".equalsIgnoreCase(r.getName().name()) || "ROLE_ADMIN".equalsIgnoreCase(r.getName().name()))))
                .orElse(false);
    }

    private SmartUploadJobView toJobView(SmartUploadJobEntity j) {
        String docUrl = j.getDocumentId() != null ? "/documents/" + j.getDocumentId() : null;
        String coverUrl = j.getDocumentId() != null ? "/documents/" + j.getDocumentId() + "/cover" : null;
        return new SmartUploadJobView(
                j.getJobId(), j.getBatchId(), j.getUploadMode(), j.getAnalysisMode(),
                j.getStatus(), j.getCurrentStage(), j.getStageLabel(),
                j.getFileName(), j.getMimeType(), j.getFileSizeBytes(), j.getFileSha256(),
                j.getTotalPages(), j.getExtractedChunkCount(), j.getAnalyzedChunkCount(), j.isOcrUsed(),
                j.getDocumentId(), docUrl, coverUrl,
                j.getProposedMajorName(), j.getProposedDepartmentId(),
                j.getRetryCount(), j.getMaxRetries(),
                deserializeStages(j.getStagesJson()),
                deserialize(j.getMetadataJson(), EnrichedMetadata.class),
                deserializeVerifiedMap(j.getVerificationJson()),
                deserialize(j.getDuplicateReportJson(), DuplicateReport.class),
                j.getErrorCode(), j.getErrorMessage(),
                j.getOpenaiCalls(), j.getInputTokens(), j.getOutputTokens(), j.getEstimatedCostUsd(), j.isCacheHit(),
                toInstant(j.getCreatedAt()), toInstant(j.getUpdatedAt())
        );
    }

    private static void cleanupStagedFileQuietly(String path) {
        if (path == null || path.isBlank()) return;
        try { Files.deleteIfExists(Paths.get(path)); } catch (Exception ignored) {}
    }

    private String serializeQuietly(Object obj) {
        if (obj == null) return null;
        try { return json.writeValueAsString(obj); } catch (Exception ex) { return null; }
    }

    private <T> T deserialize(String raw, Class<T> type) {
        if (raw == null || raw.isBlank()) return null;
        try { return json.readValue(raw, type); } catch (Exception ex) { return null; }
    }

    private List<StageRecord> deserializeStages(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try { return json.readValue(raw, new TypeReference<List<StageRecord>>() {}); } catch (Exception ex) { return List.of(); }
    }

    private Map<String, VerifiedField> deserializeVerifiedMap(String raw) {
        if (raw == null || raw.isBlank()) return Map.of();
        try { return json.readValue(raw, new TypeReference<Map<String, VerifiedField>>() {}); } catch (Exception ex) { return Map.of(); }
    }

    private List<String> deserializeList(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try { return json.readValue(raw, new TypeReference<List<String>>() {}); } catch (Exception ex) { return List.of(); }
    }

    private Map<String, Object> deserializeMap(String raw) {
        if (raw == null || raw.isBlank()) return Map.of();
        try { return json.readValue(raw, new TypeReference<Map<String, Object>>() {}); } catch (Exception ex) { return Map.of(); }
    }

    private static Instant toInstant(LocalDateTime dt) {
        return dt == null ? null : dt.atZone(ZoneId.systemDefault()).toInstant();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }

    private static String stripExt(String fileName) {
        if (fileName == null) return "Tài liệu học tập";
        int idx = fileName.lastIndexOf('.');
        return idx > 0 ? fileName.substring(0, idx) : fileName;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private static String parseLanguage(String raw) {
        if (raw == null || raw.isBlank()) return "vi";
        String l = raw.trim().toLowerCase(Locale.ROOT);
        return List.of("vi", "en", "fr", "other").contains(l) ? l : "vi";
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> cls, String raw, E fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Enum.valueOf(cls, raw.trim().toUpperCase(Locale.ROOT)); } catch (Exception ex) { return fallback; }
    }

    /** Adapter nhẹ để lưu tệp PDF đã stage bằng {@link FileStorageService#store(MultipartFile)}. */
    private static final class StagedPathMultipartFile implements MultipartFile {
        private final Path path;
        private final String originalFilename;
        private final String contentType;

        StagedPathMultipartFile(Path path, String originalFilename, String contentType) {
            this.path = path;
            this.originalFilename = originalFilename;
            this.contentType = contentType;
        }

        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return originalFilename; }
        @Override public String getContentType() { return contentType; }
        @Override public boolean isEmpty() { return getSize() == 0; }
        @Override public long getSize() { try { return Files.size(path); } catch (IOException e) { return 0L; } }
        @Override public byte[] getBytes() throws IOException { return Files.readAllBytes(path); }
        @Override public InputStream getInputStream() throws IOException { return Files.newInputStream(path); }
        @Override public void transferTo(File dest) throws IOException { Files.copy(path, dest.toPath(), StandardCopyOption.REPLACE_EXISTING); }
    }
}
