const { loadTodos, saveTodos, clearStorage } = require("./storage.js");

const MAX_TODO_LENGTH = 200;

// DOM elements (may be null in jsdom tests without index.html loaded)
const form = document.getElementById("todo-form");
const input = document.getElementById("todo-input");
const list = document.getElementById("todo-list");
const itemsLeft = document.getElementById("items-left");
const clearBtn = document.getElementById("clear-completed");
const filterBtns = document.querySelectorAll(".filter-btn");

let todos = loadTodos();
let filter = "all"; // all | active | completed

let nextId = 1;
if (todos.length) {
    nextId = Math.max(...todos.map((t) => t.id), 0) + 1;
}

// Exposed for tests so state can be reset between cases.
function resetForTesting() {
    todos = [];
    nextId = 1;
    filter = "all";
    save();
}

function save() {
    const ok = saveTodos(todos);
    if (!ok) {
        console.warn("Storage write failed; todos may not persist.");
    }
    render();
}

function validateTodoText(text) {
    if (typeof text !== "string") return { valid: false, error: "Text must be a string." };
    const trimmed = text.trim();
    if (!trimmed) return { valid: false, error: "Todo text cannot be empty." };
    if (trimmed.length > MAX_TODO_LENGTH) {
        return { valid: false, error: `Todo text must be ${MAX_TODO_LENGTH} characters or fewer.` };
    }
    return { valid: true, text: trimmed };
}

function addTodo(text) {
    const validation = validateTodoText(text);
    if (!validation.valid) {
        const event = new CustomEvent("todo:error", {
            detail: { error: validation.error },
        });
        document.dispatchEvent(event);
        return null;
    }

    const todo = {
        id: nextId++,
        text: validation.text,
        completed: false,
        createdAt: Date.now(),
    };

    todos.push(todo);
    save();
    return todo;
}

function toggleTodo(id) {
    const todo = todos.find((t) => t.id === id);
    if (todo) {
        todo.completed = !todo.completed;
        save();
        return todo;
    }
    return null;
}

function deleteTodo(id) {
    const index = todos.findIndex((t) => t.id === id);
    if (index === -1) return false;

    todos.splice(index, 1);
    save();
    return true;
}

function clearCompleted() {
    const before = todos.length;
    todos = todos.filter((t) => !t.completed);
    if (todos.length !== before) {
        save();
        return true;
    }
    return false;
}

function clearAll() {
    todos = [];
    nextId = 1;
    save();
}

function setFilter(newFilter) {
    if (!["all", "active", "completed"].includes(newFilter)) {
        return;
    }
    filter = newFilter;
    render();
}

function getFilteredTodos() {
    if (filter === "active") return todos.filter((t) => !t.completed);
    if (filter === "completed") return todos.filter((t) => t.completed);
    return todos;
}

function escapeHtml(text) {
    const div = document.createElement("div");
    div.textContent = text;
    return div.innerHTML;
}

function createTodoElement(todo) {
    const li = document.createElement("li");
    li.className = `todo-item${todo.completed ? " completed" : ""}`;
    li.dataset.id = todo.id;

    const checkbox = document.createElement("input");
    checkbox.type = "checkbox";
    checkbox.className = "todo-checkbox";
    checkbox.checked = todo.completed;
    checkbox.setAttribute("aria-label", `Mark "${escapeHtml(todo.text)}" as ${todo.completed ? "active" : "completed"}`);
    checkbox.addEventListener("change", () => toggleTodo(todo.id));

    const span = document.createElement("span");
    span.className = "todo-text";
    span.textContent = todo.text;

    const del = document.createElement("button");
    del.className = "btn-delete";
    del.textContent = "×";
    del.setAttribute("aria-label", `Delete "${escapeHtml(todo.text)}"`);
    del.type = "button";
    del.addEventListener("click", () => deleteTodo(todo.id));

    li.appendChild(checkbox);
    li.appendChild(span);
    li.appendChild(del);
    return li;
}

function render() {
    // No-op when there is no DOM (e.g. jsdom tests without index.html)
    if (!list || !itemsLeft || !clearBtn) return;

    const filtered = getFilteredTodos();
    const fragment = document.createDocumentFragment();

    if (filtered.length === 0) {
        const empty = document.createElement("li");
        empty.className = "empty";
        empty.textContent = filter === "all"
            ? "No todos yet. Add one above!"
            : `No ${filter} todos.`;
        fragment.appendChild(empty);
    } else {
        filtered.forEach((todo) => {
            fragment.appendChild(createTodoElement(todo));
        });
    }

    list.innerHTML = "";
    list.appendChild(fragment);

    const activeCount = todos.filter((t) => !t.completed).length;
    itemsLeft.textContent = `${activeCount} item${activeCount !== 1 ? "s" : ""} left`;
    itemsLeft.setAttribute("aria-live", "polite");
    clearBtn.disabled = todos.every((t) => !t.completed);

    // Sync filter button active states
    filterBtns.forEach((btn) => {
        btn.classList.toggle("active", btn.dataset.filter === filter);
        btn.setAttribute("aria-pressed", btn.dataset.filter === filter);
    });
}

function init() {
    if (!form || !input || !list) {
        console.warn("Required DOM elements missing; app will not initialize.");
        return;
    }

    form.addEventListener("submit", (e) => {
        e.preventDefault();
        addTodo(input.value);
        input.value = "";
        input.focus();
    });

    clearBtn.addEventListener("click", clearCompleted);

    filterBtns.forEach((btn) => {
        btn.addEventListener("click", () => setFilter(btn.dataset.filter));
    });

    render();
}

// Auto-initialize in the browser
if (typeof window !== "undefined" && document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
} else if (typeof window !== "undefined") {
    init();
}

module.exports = {
    addTodo,
    toggleTodo,
    deleteTodo,
    clearCompleted,
    clearAll,
    getFilteredTodos,
    setFilter,
    init,
    resetForTesting,
    validateTodoText,
    MAX_TODO_LENGTH,
};