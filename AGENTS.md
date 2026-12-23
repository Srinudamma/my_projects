# Project Instructions

## Goal
Build a simple local Kanban board web app in Java with three columns (`todo`, `in_progress`, `done`) saved to `board.txt` (tab-separated `id`, `status`, `title` per line so no external JSON library is needed).

## Files to Maintain
- `KanbanServer.java`: Single-file Java server bound to `http://127.0.0.1:8000` using only built-in JDK APIs (`com.sun.net.httpserver.HttpServer`, `java.nio.file.*`, `java.util.UUID`). Serves `index.html` and JSON endpoints:
  - `GET /api/tasks` — returns all tasks as a JSON array
  - `POST /api/tasks` — creates a task (`id`, `title`, `status`)
  - `PATCH /api/tasks/<id>` — updates `title` or `status`
  - `DELETE /api/tasks/<id>` — deletes a task
- `index.html`: Single-file UI with embedded CSS and JavaScript showing three columns (`To Do`, `In Progress`, `Done`), an add-task form, drag-and-drop plus left/right move buttons on each card, and a delete button.
- `.gitignore`: Ignores `*.class`, `board.txt`, `.venv/`, and `.env`.
- `README.md`: Short Windows PowerShell steps to compile and run `KanbanServer.java`.

## Run Command
- `java KanbanServer.java`

## Rules
- Use only the Java standard library; no Maven, Gradle, or third-party JARs.
- Bind strictly to `127.0.0.1` port `8000`.
- Create `board.txt` automatically if missing, sanitize tabs/newlines in titles, and escape JSON strings properly when building responses.
- Validate task `status` against `Set.of("todo", "in_progress", "done")` and return `400` / `404` JSON errors on invalid input or missing IDs.
- Render task titles in `index.html` with `textContent` (never raw `innerHTML`).
