package com.agentcode.delivery;

/** 一次交付确认请求。{@code kind} 区分正式稿、路径、续做、基线和收口。{@code documentPath} 仅供界面展示正文。 */
public record DeliveryConfirmRequest(String kind, String title, String body, String documentPath) {
  public DeliveryConfirmRequest {
    kind = kind == null ? "document" : kind;
    title = title == null ? "" : title;
    body = body == null ? "" : body;
    documentPath = documentPath == null ? "" : documentPath;
  }

  public DeliveryConfirmRequest(String kind, String title, String body) {
    this(kind, title, body, "");
  }
}
