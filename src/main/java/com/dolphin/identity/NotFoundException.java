package com.dolphin.identity;

/** 资源不存在或对当前主体不可见(HTTP 404,不泄露存在性)。 */
public class NotFoundException extends RuntimeException {
    public NotFoundException(String message) {
        super(message);
    }
}
