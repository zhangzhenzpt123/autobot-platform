package com.example.grokbot.interfaces.http.dto;

/** Convert an attachment to a deliverable format. */
public record CreateAttachmentDeliverableRequest(String format, String title) {
}
