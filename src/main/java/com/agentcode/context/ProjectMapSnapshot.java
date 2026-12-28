package com.agentcode.context;

/** 一次项目地图结果。裁剪时调用方要把说明展示给用户。 */
public record ProjectMapSnapshot(String text, boolean trimmed, boolean failed) {
}
