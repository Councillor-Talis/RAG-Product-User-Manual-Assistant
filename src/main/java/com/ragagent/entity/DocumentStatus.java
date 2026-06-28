package com.ragagent.entity;

/** 文档处理状态 */
public enum DocumentStatus {
    PROCESSING,   // 解析/向量化中
    COMPLETED,    // 入库完成
    FAILED        // 处理失败
}
