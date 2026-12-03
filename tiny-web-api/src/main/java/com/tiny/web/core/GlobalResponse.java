package com.tiny.web.core;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class GlobalResponse<T> {

    private int code;
    private String message;
    private T data;
    private Integer status;

    public static <T> GlobalResponse<T> ok(T data) {
        GlobalResponse<T> response = new GlobalResponse<>();
        response.setCode(ResponseCode.SUCCESS.getCode());
        response.setMessage(ResponseCode.SUCCESS.getMessage());
        response.setData(data);
        return response;
    }

    public static GlobalResponse<Void> error(ResponseCode responseCode) {
        GlobalResponse<Void> response = new GlobalResponse<>();
        response.setCode(responseCode.getCode());
        response.setMessage(responseCode.getMessage());
        response.setStatus(responseCode.getStatus().value());
        return response;
    }

    public static GlobalResponse<Void> error(int code, String message, int status) {
        GlobalResponse<Void> response = new GlobalResponse<>();
        response.setCode(code);
        response.setMessage(message);
        response.setStatus(status);
        return response;
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
