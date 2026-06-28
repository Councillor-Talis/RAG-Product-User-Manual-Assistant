package com.ragagent.controller;

import com.ragagent.entity.DocumentEntity;
import com.ragagent.service.DocumentService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 文档管理接口：上传入库、列表查询。
 */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    /** 上传并入库一个文档 */
    @PostMapping("/upload")
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file) {
        DocumentEntity entity = documentService.upload(file);
        return toView(entity);
    }

    /** 列出所有已上传文档 */
    @GetMapping
    public List<Map<String, Object>> list() {
        return documentService.listAll().stream().map(this::toView).collect(Collectors.toList());
    }

    /** 删除一个文档（同时清理向量库与磁盘文件） */
    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        documentService.delete(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("id", id);
        return m;
    }

    private Map<String, Object> toView(DocumentEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("fileName", e.getFileName());
        m.put("contentType", e.getContentType());
        m.put("fileSize", e.getFileSize());
        m.put("status", e.getStatus());
        m.put("chunkCount", e.getChunkCount());
        m.put("errorMessage", e.getErrorMessage());
        m.put("createdAt", e.getCreatedAt());
        return m;
    }
}
