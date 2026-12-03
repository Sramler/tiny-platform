package com.tiny.platform.infrastructure.scheduling.exception;

import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;

/** 调度 HTTP 边界的统一业务异常。 */
public class SchedulingException extends BusinessException {

    public SchedulingException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public SchedulingException(ErrorCode errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
