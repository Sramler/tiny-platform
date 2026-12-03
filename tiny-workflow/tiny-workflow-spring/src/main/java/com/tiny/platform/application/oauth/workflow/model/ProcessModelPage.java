package com.tiny.platform.application.oauth.workflow.model;

import java.util.List;

public record ProcessModelPage<T>(List<T> content,long totalElements,int number,int size) {
    public ProcessModelPage { content=List.copyOf(content); }
}
