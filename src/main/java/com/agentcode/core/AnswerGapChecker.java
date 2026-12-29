package com.agentcode.core;

import com.agentcode.mode.TurnIntentClassifier;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 判断阅读轮的最终回复有没有给出所问结论，并生成补答指令和未形成结论说明。
 *
 * <p>只做判定和固定文案，不调用模型，也不代写业务结论。
 */
public final class AnswerGapChecker {
  public static final String RETRY_NOTICE = "正在补答";
  public static final String GAP_HEADER = "本轮没有形成结论";
  private static final int MIN_ANSWER_CHARS = 20;
  private static final int MIN_BODY_CHARS = 40;
  private static final int MAX_LISTED_PATHS = 20;

  private static final Set<String> GREETINGS = Set.of(
      "你好", "您好", "hi", "hello", "在吗", "在么", "谢谢", "收到");
  private static final List<String> QUESTION_MARKERS = List.of(
      "职责", "做什么", "做了什么", "干什么", "干嘛", "干啥", "作用", "用途", "负责什么",
      "调用", "谁在", "谁用", "谁使用", "谁引用", "哪里用", "被谁",
      "行为", "怎么保存", "怎么恢复", "怎么工作", "怎么实现", "如何工作", "如何实现");
  private static final List<String> DEFLECTIONS = List.of(
      "需要继续看", "可以继续问", "直接说", "指定调用链", "继续指定", "还没看完",
      "要继续看", "想继续看", "需要我继续", "要我继续", "告诉我", "请指定", "你想看", "想看哪");
  private static final Pattern SUBJECT = Pattern.compile(
      "[\\w-]+\\.[A-Za-z]{1,5}\\b|\\b[A-Z][a-z0-9]+[A-Z][A-Za-z0-9]*");

  private AnswerGapChecker() {
  }

  /** 用户是否在问仓库职责、行为或调用关系。不依赖评估轮分类，因为“看调用方”常被判成修改轮。 */
  public static boolean shouldCheck(String task) {
    String text = task == null ? "" : task.trim();
    // “怎么实现”里的“实现”是在问现状，判断修改意图前先去掉这类问法。
    String rest = text.replace("怎么实现", "").replace("如何实现", "");
    if (text.isEmpty() || TurnIntentClassifier.hasModifyIntent(rest)) return false;
    if (isGreeting(text)) return false;
    return QUESTION_MARKERS.stream().anyMatch(text::contains);
  }

  public static boolean isGreeting(String task) {
    if (task == null) return false;
    return GREETINGS.contains(task.trim().replaceAll("[\\p{Punct}。！？，\\s]+$", "").toLowerCase(Locale.ROOT));
  }

  /** 回复过短，或去掉推回给用户的句子后几乎没有正文时，视为没有结论。 */
  public static boolean isMissingConclusion(String answer) {
    String text = answer == null ? "" : answer.trim();
    if (text.contains("结论") && SUBJECT.matcher(text).find()) return false;
    if (length(text) < MIN_ANSWER_CHARS) return true;
    if (!deflects(text)) return false;
    int body = 0;
    for (String sentence : text.split("[。！？!?\\n]")) {
      if (!deflects(sentence)) body += length(sentence);
    }
    return body < MIN_BODY_CHARS;
  }

  /** 只放进补答请求的内部指令，不写回会话。 */
  public static String retryPrompt(String task, Collection<String> read, Collection<String> searched) {
    return "你刚才的回复没有回答用户的问题。请根据本轮已经读到的内容，直接给出结论和依据，"
        + "不要再调用工具，也不要把问题推回给用户。没读到的部分写在未知里。\n原问题：" + task
        + "\n" + pathSections(read, searched);
  }

  public static String gapNotice(Collection<String> read, Collection<String> searched) {
    return GAP_HEADER + "\n" + pathSections(read, searched) + "\n下一步：指定路径继续读，或把问题再说一次。";
  }

  private static String pathSections(Collection<String> read, Collection<String> searched) {
    List<String> onlySearched = searched.stream().filter(path -> !read.contains(path)).toList();
    return section("已读路径：", read) + "\n" + section("已检索路径：", onlySearched);
  }

  private static String section(String header, Collection<String> paths) {
    StringBuilder out = new StringBuilder(header);
    if (paths.isEmpty()) return out.append("\n- 无").toString();
    paths.stream().limit(MAX_LISTED_PATHS).forEach(path -> out.append("\n- ").append(path));
    if (paths.size() > MAX_LISTED_PATHS) {
      out.append("\n- 其余 ").append(paths.size() - MAX_LISTED_PATHS).append(" 条未列出");
    }
    return out.toString();
  }

  private static boolean deflects(String text) {
    return DEFLECTIONS.stream().anyMatch(text::contains);
  }

  private static int length(String text) {
    return text.replaceAll("\\s+", "").length();
  }
}
