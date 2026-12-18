package com.crm.common;

/**
 * 统一响应体。组件名用 success 而非 ok，避免与静态工厂 ok() 冲突（record 会自动生成同名存取方法）。
 */
public record ApiResponse<T>(boolean success, T data, String message) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null);
    }

    public static ApiResponse<Void> okEmpty() {
        return new ApiResponse<>(true, null, null);
    }

    public static <T> ApiResponse<T> fail(String message) {
        return new ApiResponse<>(false, null, message);
    }
}
