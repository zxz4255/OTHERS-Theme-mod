package net.ccbluex.liquidbounce.ui.clickgui.codex.chat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.ccbluex.liquidbounce.features.module.ClientModule;
import net.ccbluex.liquidbounce.ui.clickgui.codex.CodexBridge;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Safe, client-scoped agent tools for the Codex ClickGUI assistant.
 * File access is strictly confined to {@code LiquidBounce/codex/work}, and no OS shell commands are exposed.
 */
public final class CodexTools {
    private static final int MAX_READ_CHARS = 100_000;

    private CodexTools() {
    }

    public static JsonArray definitions() {
        JsonArray tools = new JsonObjectArrayBuilder().build();
        return tools;
    }

    private static final class JsonObjectArrayBuilder {
        JsonArray build() {
            JsonArray tools = new JsonArray();

            JsonObject listModProps = new JsonObject();
            listModProps.add("category", property("string", "可选分类过滤，如 Combat、Movement、Player、World、Render、Exploit、Misc、Fun"));
            listModProps.add("query", property("string", "可选关键词过滤"));
            tools.add(tool("list_modules", "列出客户端模块、所属分类与当前启用状态。", listModProps));

            JsonObject modSettingsProps = new JsonObject();
            modSettingsProps.add("module", property("string", "模块名称，如 KillAura、Scaffold、ClickGUI"));
            tools.add(tool("get_module_settings", "读取指定模块当前的可见设置项与当前值。", modSettingsProps, "module"));

            JsonObject toggleProps = new JsonObject();
            toggleProps.add("module", property("string", "模块名称"));
            toggleProps.add("enabled", property("boolean", "true 启用，false 关闭"));
            tools.add(tool("toggle_module", "启用或关闭指定客户端模块并保存配置。", toggleProps, "module", "enabled"));

            JsonObject setSettingProps = new JsonObject();
            setSettingProps.add("module", property("string", "模块名称"));
            setSettingProps.add("setting", property("string", "设置项名称（或从 get_module_settings 获取的键名）"));
            setSettingProps.add("value", property("string", "目标值（布尔 on/off、模式名、或 0..1 比例 / 数值）"));
            tools.add(tool("set_module_setting", "修改指定模块的设置项并保存配置。", setSettingProps, "module", "setting", "value"));

            JsonObject cmdProps = new JsonObject();
            cmdProps.add("command", property("string", "客户端指令内容（可带或不带前缀 .，如 toggle Sprint 或 binds）"));
            tools.add(tool("run_client_command", "执行 LiquidBounce 客户端内部指令。", cmdProps, "command"));

            JsonObject planProps = new JsonObject();
            JsonObject stepItem = new JsonObject();
            stepItem.addProperty("type", "object");
            JsonObject stepFields = new JsonObject();
            stepFields.add("step", property("string", "步骤说明"));
            stepFields.add("status", property("string", "pending | in_progress | completed"));
            stepItem.add("properties", stepFields);
            JsonObject planArray = property("array",
                    "完整计划步骤列表，每项 {\"step\": 描述, \"status\": \"pending|in_progress|completed\"}；每次提交全量列表");
            planArray.add("items", stepItem);
            planProps.add("plan", planArray);
            tools.add(tool("update_plan",
                    "创建或更新当前任务的步骤计划，界面会渲染成步骤清单卡片。",
                    planProps, "plan"));

            JsonObject listFileProps = new JsonObject();
            listFileProps.add("path", property("string", "相对 LiquidBounce/codex/work 的子目录，空或 . 表示根目录"));
            tools.add(tool("list_workspace_files", "列出 LiquidBounce/codex/work 工作区内的文件。", listFileProps));

            JsonObject readFileProps = new JsonObject();
            readFileProps.add("path", property("string", "相对 LiquidBounce/codex/work 的文件路径"));
            tools.add(tool("read_workspace_file", "读取 LiquidBounce/codex/work 工作区内的 UTF-8 文本文件。", readFileProps, "path"));

            JsonObject writeFileProps = new JsonObject();
            writeFileProps.add("path", property("string", "相对 LiquidBounce/codex/work 的文件路径"));
            writeFileProps.add("content", property("string", "完整 UTF-8 文本内容"));
            tools.add(tool("write_workspace_file", "在 LiquidBounce/codex/work 工作区内写入 UTF-8 文本文件。",
                    writeFileProps, "path", "content"));

            return tools;
        }
    }

    public static String instructions() {
        return """
                你是运行在 LiquidBounce Nextgen 客户端 Codex ClickGUI 内的配置与模块助手。
                当用户要求查看模块、开启或关闭功能、调整参数或执行客户端指令时，优先调用 list_modules、get_module_settings、toggle_module、set_module_setting、run_client_command 完成真实操作。
                多步任务可先调用 update_plan 提交步骤计划（status: pending | in_progress | completed），界面会实时渲染步骤卡片。
                工作区文件工具仅限访问 LiquidBounce/codex/work 目录。
                """;
    }

    public static String execute(String name, JsonObject args) throws IOException {
        return switch (name) {
            case "list_modules" -> listModules(string(args, "category", ""), string(args, "query", ""));
            case "get_module_settings" -> getModuleSettings(string(args, "module", ""));
            case "toggle_module" -> toggleModule(string(args, "module", ""), booleanValue(args, "enabled", true));
            case "set_module_setting" -> setModuleSetting(
                    string(args, "module", ""),
                    string(args, "setting", ""),
                    string(args, "value", "")
            );
            case "run_client_command" -> runClientCommand(string(args, "command", ""));
            case "update_plan" -> updatePlan(args);
            case "list_workspace_files" -> listWorkspaceFiles(resolveSafe(args, "path", "."));
            case "read_workspace_file" -> readWorkspaceFile(resolveSafe(args, "path", ""));
            case "write_workspace_file" -> writeWorkspaceFile(resolveSafe(args, "path", ""), string(args, "content", ""));
            default -> "错误: 未知工具 " + name;
        };
    }

    public static void cancel() {
        // Client-only synchronous/render-thread operations; nothing external to kill.
    }

    private static String listModules(String categoryFilter, String queryFilter) {
        String catLower = categoryFilter.trim().toLowerCase(Locale.ROOT);
        String qLower = queryFilter.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (ClientModule mod : CodexBridge.allModules()) {
            CodexBridge.CodexCategory cat = CodexBridge.categoryOf(mod);
            if (!catLower.isEmpty()
                    && !cat.getEnglishName().toLowerCase(Locale.ROOT).equals(catLower)
                    && !cat.getZhName().equals(catLower)) {
                continue;
            }
            String desc = CodexBridge.moduleDescription(mod);
            if (!qLower.isEmpty()
                    && !mod.getName().toLowerCase(Locale.ROOT).contains(qLower)
                    && !desc.toLowerCase(Locale.ROOT).contains(qLower)) {
                continue;
            }
            sb.append("- [").append(CodexBridge.isEnabled(mod) ? "ON" : "OFF").append("] ")
                    .append(mod.getName()).append(" (").append(cat.getEnglishName()).append("): ")
                    .append(desc).append('\n');
            count++;
        }
        return count == 0 ? "未找到匹配的模块。" : "共 " + count + " 个模块:\n" + sb.toString().stripTrailing();
    }

    private static String getModuleSettings(String moduleName) {
        ClientModule mod = CodexBridge.findModule(moduleName);
        if (mod == null) return "未找到模块: " + moduleName;
        List<CodexBridge.SettingItem> items = CodexBridge.flattenSettings(mod);
        StringBuilder sb = new StringBuilder();
        sb.append(mod.getName()).append(" [").append(CodexBridge.isEnabled(mod) ? "已启用" : "未启用")
                .append("] 按键: ").append(CodexBridge.moduleBindText(mod)).append('\n');
        for (CodexBridge.SettingItem item : items) {
            sb.append("  ".repeat(Math.max(0, item.getIndent() + 1)))
                    .append(item.getName()).append(" (").append(item.getKind().name()).append("): ")
                    .append(item.getDisplayValue());
            if (item.getKind() == CodexBridge.SettingKind.MODE) {
                sb.append(" [可选: ").append(String.join(", ", item.getModes())).append(']');
            }
            sb.append('\n');
        }
        return sb.toString().stripTrailing();
    }

    private static String toggleModule(String moduleName, boolean enabled) {
        ClientModule mod = CodexBridge.findModule(moduleName);
        if (mod == null) return "未找到模块: " + moduleName;
        return runOnMainThread(() -> {
            if (CodexBridge.isEnabled(mod) != enabled) {
                CodexBridge.toggleModule(mod);
            }
            return mod.getName() + " 已" + (CodexBridge.isEnabled(mod) ? "启用" : "关闭");
        });
    }

    private static String setModuleSetting(String moduleName, String settingName, String rawValue) {
        ClientModule mod = CodexBridge.findModule(moduleName);
        if (mod == null) return "未找到模块: " + moduleName;
        return runOnMainThread(() -> {
            List<CodexBridge.SettingItem> items = CodexBridge.flattenSettings(mod);
            CodexBridge.SettingItem target = null;
            for (CodexBridge.SettingItem item : items) {
                if (item.getName().equalsIgnoreCase(settingName) || item.getKey().equalsIgnoreCase(settingName)
                        || item.getKey().toLowerCase(Locale.ROOT).endsWith("." + settingName.toLowerCase(Locale.ROOT))) {
                    target = item;
                    break;
                }
            }
            if (target == null) {
                return "未找到设置项: " + settingName;
            }
            switch (target.getKind()) {
                case BOOL -> {
                    boolean want = rawValue.equalsIgnoreCase("true") || rawValue.equalsIgnoreCase("on") || rawValue.equals("1");
                    if (target.getBool() != want) target.toggleBool();
                }
                case MODE -> target.setMode(rawValue.trim());
                case SLIDER -> {
                    try {
                        float f = Float.parseFloat(rawValue.trim());
                        target.setFraction(Math.max(0f, Math.min(1f, f)));
                        CodexBridge.saveConfigs();
                    } catch (NumberFormatException e) {
                        return "数值比例无效（请传 0.0~1.0 或使用 run_client_command value 命令）: " + rawValue;
                    }
                }
                default -> {
                    return "该设置项类型 (" + target.getKind() + ") 请在面板中直接调整。";
                }
            }
            return "已更新 " + mod.getName() + " -> " + target.getName() + " = " + target.getDisplayValue();
        });
    }

    private static String runClientCommand(String command) {
        String raw = command.trim();
        String prefix = CodexBridge.commandPrefix();
        if (raw.startsWith(prefix)) {
            raw = raw.substring(prefix.length()).trim();
        }
        if (raw.isEmpty()) return "指令为空。";
        final String line = raw;
        return runOnMainThread(() -> {
            boolean ok = CodexBridge.executeCommand(line);
            return ok ? "已执行客户端指令: ." + line : "执行指令失败: ." + line;
        });
    }

    private static String updatePlan(JsonObject args) {
        if (args == null || !args.has("plan") || !args.get("plan").isJsonArray()) {
            return "计划为空";
        }
        JsonArray plan = args.getAsJsonArray("plan");
        int done = 0;
        for (JsonElement el : plan) {
            if (el.isJsonObject() && "completed".equalsIgnoreCase(string(el.getAsJsonObject(), "status", ""))) {
                done++;
            }
        }
        return "计划已更新 (" + done + "/" + plan.size() + " 已完成)";
    }

    private static Path resolveSafe(JsonObject args, String key, String fallback) throws IOException {
        Path root = CodexBridge.workspaceDir().toAbsolutePath().normalize();
        String raw = string(args, key, fallback).trim();
        if (raw.isEmpty()) raw = fallback;
        Path candidate = root.resolve(raw).normalize();
        if (!candidate.startsWith(root)) {
            throw new IOException("路径超出 LiquidBounce/codex/work 工作区范围: " + raw);
        }
        return candidate;
    }

    private static String listWorkspaceFiles(Path dir) throws IOException {
        if (!Files.exists(dir)) return "目录不存在";
        if (!Files.isDirectory(dir)) return dir.getFileName().toString();
        Path root = CodexBridge.workspaceDir().toAbsolutePath().normalize();
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path p : stream.sorted().limit(200).toList()) {
                sb.append(root.relativize(p)).append(Files.isDirectory(p) ? "/" : "").append('\n');
            }
        }
        return sb.isEmpty() ? "（空目录）" : sb.toString().stripTrailing();
    }

    private static String readWorkspaceFile(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return "文件不存在: " + file.getFileName();
        String content = Files.readString(file, StandardCharsets.UTF_8);
        return content.length() > MAX_READ_CHARS ? content.substring(0, MAX_READ_CHARS) + "\n…（已截断）" : content;
    }

    private static String writeWorkspaceFile(Path file, String content) throws IOException {
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return "已写入 " + CodexBridge.workspaceDir().toAbsolutePath().normalize().relativize(file);
    }

    private static String runOnMainThread(java.util.function.Supplier<String> task) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) {
            return task.get();
        }
        CompletableFuture<String> fut = new CompletableFuture<>();
        mc.execute(() -> {
            try {
                fut.complete(task.get());
            } catch (Throwable t) {
                fut.complete("执行异常: " + t.getMessage());
            }
        });
        try {
            return fut.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            return "等待主线程超时: " + e.getMessage();
        }
    }

    private static JsonObject tool(String name, String description, JsonObject properties, String... required) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", properties);
        JsonArray requiredFields = new JsonArray();
        for (String field : required) requiredFields.add(field);
        schema.add("required", requiredFields);
        JsonObject tool = new JsonObject();
        tool.addProperty("type", "function");
        tool.addProperty("name", name);
        tool.addProperty("description", description);
        tool.add("parameters", schema);
        return tool;
    }

    private static JsonObject property(String type, String description) {
        JsonObject property = new JsonObject();
        property.addProperty("type", type);
        property.addProperty("description", description);
        return property;
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json != null && json.has(key) && json.get(key).isJsonPrimitive()
                ? json.get(key).getAsString() : fallback;
    }

    private static boolean booleanValue(JsonObject json, String key, boolean fallback) {
        try {
            return json != null && json.has(key) && json.get(key).isJsonPrimitive()
                    ? json.get(key).getAsBoolean() : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
