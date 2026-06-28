package com.ragagent.service;

import com.ragagent.entity.DocumentEntity;
import com.ragagent.entity.DocumentStatus;
import com.ragagent.repository.DocumentRepository;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentParser;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.parser.apache.tika.ApacheTikaDocumentParser;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.UUID;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

/**
 * 文档入库服务：保存文件 -> Tika 解析 -> 分块 -> 向量化(硅基流动) -> 存入 Redis 向量库。
 */
@Slf4j
@Service
public class DocumentService {

    private final DocumentRepository documentRepository;
    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;

    @Value("${rag.upload.dir}")
    private String uploadDir;
    @Value("${rag.chunk.size}")
    private int chunkSize;
    @Value("${rag.chunk.overlap}")
    private int chunkOverlap;

    public DocumentService(DocumentRepository documentRepository,
                           EmbeddingModel embeddingModel,
                           EmbeddingStore<TextSegment> embeddingStore) {
        this.documentRepository = documentRepository;
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
    }

    /**
     * 上传并同步处理一个文档。
     * 第一步先用同步处理，逻辑清晰；后续大文件再改异步。
     */
    public DocumentEntity upload(MultipartFile file) {
        // 1. 保存文件到磁盘
        Path storedPath = saveFile(file);

        // 2. 先落一条 PROCESSING 记录
        DocumentEntity entity = new DocumentEntity();
        entity.setFileName(file.getOriginalFilename());
        entity.setStoredPath(storedPath.toString());
        entity.setContentType(file.getContentType());
        entity.setFileSize(file.getSize());
        entity.setStatus(DocumentStatus.PROCESSING);
        entity = documentRepository.save(entity);

        // 3. 解析 -> 分块 -> 向量化 -> 存储
        try {
            int chunkCount = ingest(storedPath, entity);
            entity.setChunkCount(chunkCount);
            entity.setStatus(DocumentStatus.COMPLETED);
            documentRepository.save(entity);
            log.info("文档入库完成: id={}, 文件={}, 切块数={}", entity.getId(), entity.getFileName(), chunkCount);
        } catch (Exception e) {
            entity.setStatus(DocumentStatus.FAILED);
            entity.setErrorMessage(e.getMessage());
            documentRepository.save(entity);
            log.error("文档入库失败: id={}, 文件={}", entity.getId(), entity.getFileName(), e);
            throw new RuntimeException("文档处理失败: " + e.getMessage(), e);
        }
        return entity;
    }

    /** 解析 + 分块 + 向量化 + 存储，返回切块数量 */
    private int ingest(Path path, DocumentEntity entity) throws Exception {
        // 解析（Tika 支持 PDF/Word/PPT/TXT 等）
        DocumentParser parser = new ApacheTikaDocumentParser();
        Document document;
        try (InputStream is = Files.newInputStream(path)) {
            document = parser.parse(is);
        }
        // 写入元数据，供检索时按文档溯源/过滤
        document.metadata().put("documentId", String.valueOf(entity.getId()));
        document.metadata().put("fileName", entity.getFileName());

        // 分块（按字符，带重叠）；metadata 会随之复制到每个块
        DocumentSplitter splitter = DocumentSplitters.recursive(chunkSize, chunkOverlap);
        List<TextSegment> segments = splitter.split(document);
        if (segments.isEmpty()) {
            throw new IllegalStateException("文档解析后内容为空，无法切块（可能是扫描件/空文件）");
        }

        // 向量化并存入 Redis
        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
        embeddingStore.addAll(embeddings, segments);
        return segments.size();
    }

    /** 列出所有文档 */
    public List<DocumentEntity> listAll() {
        return documentRepository.findAll();
    }

    /**
     * 删除一个文档：清理 Redis 向量 + 删除磁盘文件 + 删除 MySQL 记录。
     * 即使向量或文件不存在（如 FAILED 文档）也不影响记录删除。
     */
    public void delete(Long id) {
        DocumentEntity entity = documentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("文档不存在: id=" + id));

        // 1. 删除向量库中该文档的所有切块（按 documentId 元数据过滤）
        try {
            Filter byDocument = metadataKey("documentId").isEqualTo(String.valueOf(id));
            embeddingStore.removeAll(byDocument);
        } catch (Exception e) {
            log.warn("删除向量失败（忽略，继续删除记录）: id={}", id, e);
        }

        // 2. 删除磁盘文件
        try {
            if (entity.getStoredPath() != null) {
                Files.deleteIfExists(Paths.get(entity.getStoredPath()));
            }
        } catch (Exception e) {
            log.warn("删除磁盘文件失败（忽略）: path={}", entity.getStoredPath(), e);
        }

        // 3. 删除 MySQL 记录
        documentRepository.delete(entity);
        log.info("文档已删除: id={}, 文件={}", id, entity.getFileName());
    }

    /** 把上传文件保存到磁盘，返回存储路径 */
    private Path saveFile(MultipartFile file) {
        try {
            Path dir = Paths.get(uploadDir);
            Files.createDirectories(dir);
            String original = file.getOriginalFilename() == null ? "file" : file.getOriginalFilename();
            String ext = original.contains(".") ? original.substring(original.lastIndexOf('.')) : "";
            Path target = dir.resolve(UUID.randomUUID() + ext);
            file.transferTo(target);
            return target;
        } catch (Exception e) {
            throw new RuntimeException("文件保存失败: " + e.getMessage(), e);
        }
    }
}
