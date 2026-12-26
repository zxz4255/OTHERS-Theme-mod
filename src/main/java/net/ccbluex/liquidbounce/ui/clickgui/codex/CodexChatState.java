package net.ccbluex.liquidbounce.ui.clickgui.codex;

import net.ccbluex.liquidbounce.features.module.ClientModule;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Local session/model/effort state for the Codex ClickGUI composer and assistant view.
 */
public final class CodexChatState {
    public enum Role { USER, ASSISTANT, CALL, THINKING }

    public record Msg(Role role, String text) {
    }

    public record Model(String slug, String displayName) {
    }

    public static final class Session {
        public final String id;
        public String title;
        public long updatedMs;
        public boolean archived;
        public final List<Msg> messages = new ArrayList<>();

        Session(String title) {
            this.id = UUID.randomUUID().toString();
            this.title = title;
            this.updatedMs = System.currentTimeMillis();
        }
    }

    public static final String[] EFFORTS = {"low", "medium", "high", "xhigh", "ultra"};
    public static final String DEFAULT_EFFORT = "medium";

    private static final List<Model> MODELS = List.of(
            new Model("gpt-5.4", "GPT-5.4"),
            new Model("gpt-5.3-codex", "GPT-5.3 Codex"),
            new Model("o4-mini", "o4-mini"),
            new Model("local-assistant", "本地指令助手")
    );

    private static final List<Session> SESSIONS = new ArrayList<>();
    private static Session current;
    private static String modelSlug = "gpt-5.3-codex";
    private static String effort = DEFAULT_EFFORT;

    private CodexChatState() {
    }

    public static void ensureLoaded() {
        if (current == null && SESSIONS.isEmpty()) {
            newSession();
        } else if (current == null) {
            current = SESSIONS.getFirst();
        }
    }

    public static List<Session> sessions() {
        List<Session> out = new ArrayList<>();
        for (Session s : SESSIONS) {
            if (!s.archived) out.add(s);
        }
        return out;
    }

    public static List<Session> archivedSessions() {
        List<Session> out = new ArrayList<>();
        for (Session s : SESSIONS) {
            if (s.archived) out.add(s);
        }
        return out;
    }

    public static Session current() {
        ensureLoaded();
        return current;
    }

    public static List<Msg> messages() {
        ensureLoaded();
        return current.messages;
    }

    public static void newSession() {
        Session s = new Session("新对话");
        SESSIONS.addFirst(s);
        current = s;
    }

    public static void openSession(Session s) {
        if (s != null) {
            current = s;
        }
    }

    public static void renameSession(Session s, String title) {
        if (s == null || title == null || title.isBlank()) return;
        s.title = title.trim();
        s.updatedMs = System.currentTimeMillis();
    }

    public static String archiveSession(Session s) {
        if (s == null) return "未找到对话";
        s.archived = true;
        if (s == current) {
            List<Session> live = sessions();
            if (live.isEmpty()) newSession();
            else current = live.getFirst();
        }
        return "已归档对话：" + s.title;
    }

    public static String unarchiveSession(Session s) {
        if (s == null) return "未找到对话";
        s.archived = false;
        current = s;
        return "已恢复对话：" + s.title;
    }

    public static void clear() {
        ensureLoaded();
        current.messages.clear();
        current.title = "新对话";
        current.updatedMs = System.currentTimeMillis();
    }

    public static List<Model> models() {
        return MODELS;
    }

    public static String model() {
        return modelSlug;
    }

    public static void setModel(String slug) {
        for (Model m : MODELS) {
            if (m.slug.equals(slug)) {
                modelSlug = slug;
                return;
            }
        }
    }

    public static String modelDisplay() {
        for (Model m : MODELS) {
            if (m.slug.equals(modelSlug)) return m.displayName;
        }
        return modelSlug;
    }

    public static String effort() {
        return effort;
    }

    public static int effortIndex() {
        for (int i = 0; i < EFFORTS.length; i++) {
            if (EFFORTS[i].equals(effort)) return i;
        }
        return 1;
    }

    public static void setEffort(String next) {
        for (String e : EFFORTS) {
            if (e.equals(next)) {
                effort = next;
                return;
            }
        }
    }

    public static String effortLabel(String e) {
        if (e == null) return "中";
        return switch (e) {
            case "low" -> "低";
            case "medium" -> "中";
            case "high" -> "高";
            case "xhigh" -> "超高";
            case "ultra" -> "Ultra";
            default -> e;
        };
    }

    public static String relativeTime(long timeMs) {
        long sec = Math.max(0L, (System.currentTimeMillis() - timeMs) / 1000L);
        if (sec < 60) return "刚刚";
        if (sec < 3600) return (sec / 60) + "分钟前";
        if (sec < 86400) return (sec / 3600) + "小时前";
        return (sec / 86400) + "天前";
    }

    public static void sendLocal(String text) {
        ensureLoaded();
        if (text == null || text.isBlank()) return;
        String trimmed = text.trim();
        if (current.messages.isEmpty()) {
            current.title = trimmed.length() > 18 ? trimmed.substring(0, 18) + "…" : trimmed;
        }
        current.updatedMs = System.currentTimeMillis();
        current.messages.add(new Msg(Role.USER, trimmed));

        String lower = trimmed.toLowerCase(Locale.ROOT);
        String prefix = CodexBridge.commandPrefix();
        if (lower.startsWith("toggle ") || lower.startsWith("开启 ") || lower.startsWith("关闭 ")) {
            String target = trimmed.substring(trimmed.indexOf(' ') + 1).trim();
            ClientModule mod = CodexBridge.findModule(target);
            if (mod != null) {
                boolean next = lower.startsWith("开启 ") ? true : lower.startsWith("关闭 ") ? false : !CodexBridge.isEnabled(mod);
                CodexBridge.setEnabled(mod, next);
                CodexBridge.saveModules();
                current.messages.add(new Msg(Role.CALL, "module.toggle(" + CodexBridge.moduleName(mod) + ") -> " + (next ? "ON" : "OFF")));
                current.messages.add(new Msg(Role.ASSISTANT, "已" + (next ? "开启" : "关闭") + "模块 **" + CodexBridge.moduleDisplayName(mod) + "**。"));
                return;
            }
        }
        if (lower.contains("help") || lower.contains("帮助") || lower.contains("指令")) {
            current.messages.add(new Msg(Role.ASSISTANT,
                    "你可以在这里直接执行客户端指令：\n"
                            + "• 输入 `" + prefix + "help` 查看全部指令\n"
                            + "• 输入 `" + prefix + "toggle KillAura` 切换模块\n"
                            + "• 或直接输入 `开启 KillAura` / `关闭 Sprint`"));
            return;
        }
        ClientModule found = CodexBridge.findModule(trimmed);
        if (found != null) {
            boolean next = CodexBridge.toggle(found);
            CodexBridge.saveModules();
            current.messages.add(new Msg(Role.CALL, "module.toggle(" + CodexBridge.moduleName(found) + ") -> " + (next ? "ON" : "OFF")));
            current.messages.add(new Msg(Role.ASSISTANT, "已将 " + CodexBridge.moduleDisplayName(found) + " 切换为 " + (next ? "开启" : "关闭") + "。"));
            return;
        }
        List<ClientModule> all = CodexBridge.modules();
        int on = 0;
        for (ClientModule m : all) {
            if (CodexBridge.isEnabled(m)) on++;
        }
        current.messages.add(new Msg(Role.ASSISTANT,
                "当前共有 " + all.size() + " 个模块，已开启 " + on + " 个。\n"
                        + "以 `" + prefix + "` 开头可直接运行客户端指令，或直接输入模块名进行切换。"));
    }
}
