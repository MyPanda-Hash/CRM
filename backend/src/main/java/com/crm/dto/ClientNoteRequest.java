package com.crm.dto;

public record ClientNoteRequest(String title, String content, Boolean pinned) {
}
