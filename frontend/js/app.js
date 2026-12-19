const { loadTodos, saveTodos } = require("./storage.js");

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
    saveTodos(todos);
    render();
}

function addTodo(text) {
    const trimmed = text.trim();
    if (!trimmed) return;

    todos.push({
        id: nextId++,
        text: trimmed,
        completed: false,
        createdAt: Date.now(),
    });
    save();
}

function toggleTodo(id) {
    const todo = todos.find((t) => t.id === id);
    if (todo) {
        todo.completed = !todo.completed;
        save();
    }
}

function deleteTodo(id) {
    todos = todos.filter((t) => t.id !== id);
    save();
}

function clearCompleted() {
    todos = todos.filter((t) => !t.completed);
    save();
}

function setFilter(newFilter) {
    filter = newFilter;
    render();
}

function getFilteredTodos() {
    if (filter === "active") return todos.filter((t) => !t.completed);
    if (filter === "completed") return todos.filter((t) => t.completed);
    return todos;
}

function createTodoElement(todo) {
    const li = document.createElement("li");
    li.className = `todo-item${todo.completed ? " completed" : ""}`;
    li.dataset.id = todo.id;

    const checkbox = document.createElement("input");
    checkbox.type = "checkbox";
    checkbox.className = "todo-checkbox";
    checkbox.checked = todo.completed;
    checkbox.addEventListener("change", () => toggleTodo(todo.id));

    const span = document.createElement("span");
    span.className = "todo-text";
    span.textContent = todo.text;

    const del = document.createElement("button");
    del.className = "btn-delete";
    del.textContent = "×";
    del.setAttribute("aria-label", "Delete");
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
    list.innerHTML = "";

    if (filtered.length === 0) {
        const empty = document.createElement("li");
        empty.className = "empty";
        empty.textContent = filter === "all"
            ? "No todos yet. Add one above!"
            : `No ${filter} todos.`;
        list.appendChild(empty);
    } else {
        filtered.forEach((todo) => {
            list.appendChild(createTodoElement(todo));
        });
    }

    const activeCount = todos.filter((t) => !t.completed).length;
    itemsLeft.textContent = `${activeCount} item${activeCount !== 1 ? "s" : ""} left`;
    clearBtn.disabled = todos.every((t) => !t.completed);
}

// Only attach event listeners in the browser (when elements exist)
if (form) {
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

    // Initial render
    render();
}

module.exports = {
    addTodo,
    toggleTodo,
    deleteTodo,
    clearCompleted,
    getFilteredTodos,
    setFilter,
    resetForTesting,
};