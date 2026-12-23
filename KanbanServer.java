import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class KanbanServer {
    private static final Set<String> STATUSES = Set.of("todo", "in_progress", "done");
    private static final Path BOARD = Path.of("board.txt");
    private static final Path INDEX = Path.of("index.html");
    private static final Object LOCK = new Object();
    private static final int MAX_BODY = 64 * 1024;

    public static void main(String[] args) throws IOException {
        ensureBoard();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8000), 0);
        server.createContext("/", KanbanServer::handle);
        server.start();
        System.out.println("Kanban board at http://127.0.0.1:8000");
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        try {
            if ("/".equals(path) || "/index.html".equals(path)) {
                if (!"GET".equals(method)) {
                    sendJson(exchange, 405, errorJson("method not allowed"));
                    return;
                }
                sendFile(exchange);
                return;
            }
            if ("/api/tasks".equals(path)) {
                if ("GET".equals(method)) {
                    sendJson(exchange, 200, tasksJson(load()));
                } else if ("POST".equals(method)) {
                    createTask(exchange);
                } else {
                    sendJson(exchange, 405, errorJson("method not allowed"));
                }
                return;
            }
            if (path.startsWith("/api/tasks/")) {
                String id = path.substring("/api/tasks/".length());
                if (id.isEmpty() || id.indexOf('/') >= 0) {
                    sendJson(exchange, 404, errorJson("task not found"));
                    return;
                }
                id = URLDecoder.decode(id, StandardCharsets.UTF_8);
                if ("PATCH".equals(method)) {
                    updateTask(exchange, id);
                } else if ("DELETE".equals(method)) {
                    deleteTask(exchange, id);
                } else {
                    sendJson(exchange, 405, errorJson("method not allowed"));
                }
                return;
            }
            sendJson(exchange, 404, errorJson("not found"));
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, errorJson(ex.getMessage()));
        } catch (IOException ex) {
            sendJson(exchange, 500, errorJson("storage error"));
        }
    }

    private static void createTask(HttpExchange exchange) throws IOException {
        Map<String, String> body = readJsonObject(exchange);
        String title = sanitizeTitle(required(body, "title"));
        if (title.isEmpty()) {
            throw new IllegalArgumentException("title is required");
        }
        String status = body.getOrDefault("status", "todo");
        requireStatus(status);
        Task created;
        synchronized (LOCK) {
            List<Task> tasks = load();
            String id = newId(tasks);
            created = new Task(id, status, title);
            tasks.add(created);
            save(tasks);
        }
        sendJson(exchange, 201, taskJson(created));
    }

    private static void updateTask(HttpExchange exchange, String id) throws IOException {
        Map<String, String> body = readJsonObject(exchange);
        if (!body.containsKey("title") && !body.containsKey("status")) {
            throw new IllegalArgumentException("title or status is required");
        }
        String title = null;
        if (body.containsKey("title")) {
            title = sanitizeTitle(body.get("title"));
            if (title.isEmpty()) {
                throw new IllegalArgumentException("title is required");
            }
        }
        String status = body.get("status");
        if (status != null) {
            requireStatus(status);
        }
        Task updated;
        synchronized (LOCK) {
            List<Task> tasks = load();
            Task task = find(tasks, id);
            if (task == null) {
                sendJson(exchange, 404, errorJson("task not found"));
                return;
            }
            if (title != null) {
                task.title = title;
            }
            if (status != null) {
                task.status = status;
            }
            save(tasks);
            updated = task;
        }
        sendJson(exchange, 200, taskJson(updated));
    }

    private static void deleteTask(HttpExchange exchange, String id) throws IOException {
        synchronized (LOCK) {
            List<Task> tasks = load();
            Task task = find(tasks, id);
            if (task == null) {
                sendJson(exchange, 404, errorJson("task not found"));
                return;
            }
            tasks.remove(task);
            save(tasks);
        }
        sendJson(exchange, 200, "{\"ok\":true}");
    }

    private static void requireStatus(String status) {
        if (!STATUSES.contains(status)) {
            throw new IllegalArgumentException("invalid status");
        }
    }

    private static String required(Map<String, String> body, String key) {
        if (!body.containsKey(key)) {
            throw new IllegalArgumentException(key + " is required");
        }
        return body.get(key);
    }

    private static String newId(List<Task> tasks) {
        String id;
        do {
            id = UUID.randomUUID().toString();
        } while (find(tasks, id) != null);
        return id;
    }

    private static Task find(List<Task> tasks, String id) {
        for (Task task : tasks) {
            if (task.id.equals(id)) {
                return task;
            }
        }
        return null;
    }

    private static String sanitizeTitle(String title) {
        if (title == null) {
            return "";
        }
        return title.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static void ensureBoard() throws IOException {
        if (Files.notExists(BOARD)) {
            Files.writeString(BOARD, "", StandardCharsets.UTF_8);
        }
    }

    private static List<Task> load() throws IOException {
        ensureBoard();
        List<Task> tasks = new ArrayList<>();
        for (String line : Files.readAllLines(BOARD, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.split("\t", 3);
            if (parts.length != 3 || parts[0].isBlank() || !STATUSES.contains(parts[1])) {
                continue;
            }
            String title = sanitizeTitle(parts[2]);
            if (title.isEmpty() || find(tasks, parts[0]) != null) {
                continue;
            }
            tasks.add(new Task(parts[0], parts[1], title));
        }
        return tasks;
    }

    private static void save(List<Task> tasks) throws IOException {
        StringBuilder out = new StringBuilder();
        for (Task task : tasks) {
            out.append(task.id).append('\t').append(task.status).append('\t').append(task.title).append('\n');
        }
        Files.writeString(BOARD, out.toString(), StandardCharsets.UTF_8);
    }

    private static Map<String, String> readJsonObject(HttpExchange exchange) throws IOException {
        byte[] raw = readBody(exchange);
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        if (text.isEmpty() || text.charAt(0) != '{') {
            throw new IllegalArgumentException("invalid json");
        }
        Parser parser = new Parser(text);
        Map<String, String> values = parser.parseObject();
        parser.skipSpace();
        if (!parser.done()) {
            throw new IllegalArgumentException("invalid json");
        }
        return values;
    }

    private static byte[] readBody(HttpExchange exchange) throws IOException {
        try (InputStream input = exchange.getRequestBody()) {
            byte[] data = input.readNBytes(MAX_BODY + 1);
            if (data.length > MAX_BODY) {
                throw new IllegalArgumentException("body too large");
            }
            return data;
        }
    }

    private static String tasksJson(List<Task> tasks) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < tasks.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(taskJson(tasks.get(i)));
        }
        json.append(']');
        return json.toString();
    }

    private static String taskJson(Task task) {
        return "{\"id\":" + jsonString(task.id)
                + ",\"status\":" + jsonString(task.status)
                + ",\"title\":" + jsonString(task.title) + "}";
    }

    private static String errorJson(String message) {
        return "{\"error\":" + jsonString(message) + "}";
    }

    private static String jsonString(String value) {
        StringBuilder json = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\b' -> json.append("\\b");
                case '\f' -> json.append("\\f");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (c < 0x20) {
                        json.append(String.format("\\u%04x", (int) c));
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        json.append('"');
        return json.toString();
    }

    private static void sendFile(HttpExchange exchange) throws IOException {
        if (Files.notExists(INDEX)) {
            sendJson(exchange, 500, errorJson("index.html missing"));
            return;
        }
        byte[] bytes = Files.readAllBytes(INDEX);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static final class Task {
        final String id;
        String status;
        String title;

        Task(String id, String status, String title) {
            this.id = id;
            this.status = status;
            this.title = title;
        }
    }

    private static final class Parser {
        private final String text;
        private int index;

        Parser(String text) {
            this.text = text;
        }

        boolean done() {
            return index >= text.length();
        }

        void skipSpace() {
            while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
        }

        Map<String, String> parseObject() {
            skipSpace();
            expect('{');
            Map<String, String> values = new LinkedHashMap<>();
            skipSpace();
            if (peek('}')) {
                index++;
                return values;
            }
            while (true) {
                skipSpace();
                String key = parseString();
                skipSpace();
                expect(':');
                skipSpace();
                String value = parseString();
                values.put(key, value);
                skipSpace();
                if (peek('}')) {
                    index++;
                    break;
                }
                expect(',');
            }
            return values;
        }

        String parseString() {
            expect('"');
            StringBuilder value = new StringBuilder();
            while (index < text.length()) {
                char c = text.charAt(index++);
                if (c == '"') {
                    return value.toString();
                }
                if (c == '\\') {
                    if (index >= text.length()) {
                        throw new IllegalArgumentException("invalid json");
                    }
                    char escaped = text.charAt(index++);
                    switch (escaped) {
                        case '"', '\\', '/' -> value.append(escaped);
                        case 'b' -> value.append('\b');
                        case 'f' -> value.append('\f');
                        case 'n' -> value.append('\n');
                        case 'r' -> value.append('\r');
                        case 't' -> value.append('\t');
                        case 'u' -> value.append(parseUnicode());
                        default -> throw new IllegalArgumentException("invalid json");
                    }
                } else if (c < 0x20) {
                    throw new IllegalArgumentException("invalid json");
                } else {
                    value.append(c);
                }
            }
            throw new IllegalArgumentException("invalid json");
        }

        char parseUnicode() {
            if (index + 4 > text.length()) {
                throw new IllegalArgumentException("invalid json");
            }
            int code = 0;
            for (int i = 0; i < 4; i++) {
                char hex = text.charAt(index++);
                int digit = Character.digit(hex, 16);
                if (digit < 0) {
                    throw new IllegalArgumentException("invalid json");
                }
                code = (code << 4) + digit;
            }
            return (char) code;
        }

        boolean peek(char expected) {
            return index < text.length() && text.charAt(index) == expected;
        }

        void expect(char expected) {
            if (!peek(expected)) {
                throw new IllegalArgumentException("invalid json");
            }
            index++;
        }
    }
}
