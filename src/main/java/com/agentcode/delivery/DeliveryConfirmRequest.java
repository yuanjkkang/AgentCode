package com.agentcode.delivery;

/** 一次交付确认请求。{@code kind} 区分正式稿、路径、续做、基线和收口。 */
public record DeliveryConfirmRequest(String kind, String title, String body) {
  public DeliveryConfirmRequest {
    kind = kind == null ? "document" : kind;
    title = title == null ? "" : title;
    body = body == null ? "" : body;
  }
}
