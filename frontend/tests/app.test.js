const {
    addTodo,
    toggleTodo,
    deleteTodo,
    clearCompleted,
    clearAll,
    getFilteredTodos,
    setFilter,
    resetForTesting,
    validateTodoText,
    MAX_TODO_LENGTH,
} = require("../js/app.js");

const { loadTodos, saveTodos, clearStorage, isStorageAvailable } = require("../js/storage.js");

// Mock localStorage for storage tests
const localStorageMock = (() => {
    let store = {};
    return {
        getItem: (key) => (store[key] !== undefined ? store[key] : null),
        setItem: (key, value) => {
            store[key] = String(value);
        },
        removeItem: (key) => {
            delete store[key];
        },
        clear: () => {
            store = {};
        },
    };
})();

Object.defineProperty(window, "localStorage", {
    value: localStorageMock,
    writable: true,
});

beforeEach(() => {
    resetForTesting();
    localStorageMock.clear();
    jest.spyOn(console, "warn").mockImplementation(() => {});
});

afterEach(() => {
    jest.restoreAllMocks();
    localStorageMock.clear();
});

describe("Todo business logic", () => {
    test("addTodo adds a new todo with id and completed=false", () => {
        addTodo("Learn JavaScript");
        const all = getFilteredTodos();
        expect(all.length).toBe(1);
        expect(all[0].text).toBe("Learn JavaScript");
        expect(all[0].completed).toBe(false);
        expect(typeof all[0].id).toBe("number");
    });

    test("toggleTodo flips completed status", () => {
        addTodo("First");
        const id = getFilteredTodos()[0].id;

        toggleTodo(id);
        expect(getFilteredTodos()[0].completed).toBe(true);

        toggleTodo(id);
        expect(getFilteredTodos()[0].completed).toBe(false);
    });

    test("deleteTodo removes the matching todo", () => {
        addTodo("One");
        addTodo("Two");
        const id = getFilteredTodos()[0].id;

        const result = deleteTodo(id);
        expect(result).toBe(true);

        const remaining = getFilteredTodos();
        expect(remaining.length).toBe(1);
        expect(remaining[0].text).toBe("Two");
    });

    test("deleteTodo returns false for missing id", () => {
        expect(deleteTodo(99999)).toBe(false);
    });

    test("clearCompleted removes only completed todos", () => {
        addTodo("Active");
        addTodo("Done");
        toggleTodo(getFilteredTodos()[1].id);

        const result = clearCompleted();
        expect(result).toBe(true);

        const remaining = getFilteredTodos();
        expect(remaining.length).toBe(1);
        expect(remaining[0].text).toBe("Active");
    });

    test("clearCompleted returns false when nothing to clear", () => {
        addTodo("Active");
        expect(clearCompleted()).toBe(false);
    });

    test("clearAll removes every todo", () => {
        addTodo("A");
        addTodo("B");
        clearAll();
        expect(getFilteredTodos().length).toBe(0);
    });

    test("getFilteredTodos respects active filter", () => {
        addTodo("A");
        addTodo("B");
        toggleTodo(getFilteredTodos()[0].id);

        setFilter("active");
        expect(getFilteredTodos().length).toBe(1);
        expect(getFilteredTodos()[0].text).toBe("B");

        setFilter("completed");
        expect(getFilteredTodos().length).toBe(1);
        expect(getFilteredTodos()[0].text).toBe("A");

        setFilter("all");
        expect(getFilteredTodos().length).toBe(2);
    });

    test("setFilter ignores invalid filter values", () => {
        addTodo("A");
        setFilter("invalid");
        expect(getFilteredTodos().length).toBe(1);
    });

    test("ignores empty/whitespace input", () => {
        addTodo("");
        addTodo("   ");
        expect(getFilteredTodos().length).toBe(0);
    });

    test("rejects text longer than MAX_TODO_LENGTH", () => {
        const longText = "a".repeat(MAX_TODO_LENGTH + 1);
        addTodo(longText);
        expect(getFilteredTodos().length).toBe(0);
    });

    test("accepts text exactly MAX_TODO_LENGTH", () => {
        const maxText = "a".repeat(MAX_TODO_LENGTH);
        addTodo(maxText);
        expect(getFilteredTodos().length).toBe(1);
    });

    test("validateTodoText returns errors for invalid input", () => {
        expect(validateTodoText("").valid).toBe(false);
        expect(validateTodoText("   ").valid).toBe(false);
        expect(validateTodoText("a".repeat(MAX_TODO_LENGTH + 1)).valid).toBe(false);
        expect(validateTodoText("valid").valid).toBe(true);
        expect(validateTodoText(null).valid).toBe(false);
    });

    test("ids are unique and incrementing", () => {
        addTodo("First");
        addTodo("Second");
        addTodo("Third");
        const ids = getFilteredTodos().map((t) => t.id);
        expect(ids[0] + 1).toBe(ids[1]);
        expect(ids[1] + 1).toBe(ids[2]);
    });
});

describe("Storage layer", () => {
    test("saveTodos and loadTodos round-trip", () => {
        const todos = [{ id: 1, text: "Test", completed: false, createdAt: 123 }];
        expect(saveTodos(todos)).toBe(true);
        const loaded = loadTodos();
        expect(loaded.length).toBe(1);
        expect(loaded[0].text).toBe("Test");
    });

    test("loadTodos returns empty array when storage is empty", () => {
        expect(loadTodos()).toEqual([]);
    });

    test("clearStorage removes persisted data", () => {
        saveTodos([{ id: 1, text: "X", completed: false, createdAt: 1 }]);
        clearStorage();
        expect(loadTodos()).toEqual([]);
    });

    test("isStorageAvailable returns boolean", () => {
        expect(typeof isStorageAvailable()).toBe("boolean");
    });
});

describe("DOM integration", () => {
    beforeEach(() => {
        document.body.innerHTML = `
            <form id="todo-form">
                <input type="text" id="todo-input" required />
                <button type="submit" id="add-btn">Add</button>
            </form>
            <ul id="todo-list"></ul>
            <div id="items-left">0 items left</div>
            <button type="button" id="clear-completed">Clear completed</button>
            <div class="filters">
                <button type="button" class="filter-btn" data-filter="all">All</button>
                <button type="button" class="filter-btn" data-filter="active">Active</button>
                <button type="button" class="filter-btn" data-filter="completed">Completed</button>
            </div>
        `;

        // Re-require to re-initialize module with fresh DOM
        jest.resetModules();
        const app = require("../js/app.js");
        app.init();
    });

    afterEach(() => {
        document.body.innerHTML = "";
    });

    test("adding a todo via the form renders it in the list", () => {
        const input = document.getElementById("todo-input");
        const form = document.getElementById("todo-form");

        input.value = "Buy milk";
        form.dispatchEvent(new Event("submit"));

        const items = document.querySelectorAll(".todo-item");
        expect(items.length).toBe(1);
        expect(items[0].textContent).toContain("Buy milk");
    });

    test("checking a checkbox marks the todo completed", () => {
        const input = document.getElementById("todo-input");
        const form = document.getElementById("todo-form");

        input.value = "Task";
        form.dispatchEvent(new Event("submit"));

        const checkbox = document.querySelector(".todo-checkbox");
        checkbox.dispatchEvent(new Event("change"));

        const item = document.querySelector(".todo-item");
        expect(item.classList.contains("completed")).toBe(true);
    });

    test("clicking delete removes the todo from the DOM", () => {
        const input = document.getElementById("todo-input");
        const form = document.getElementById("todo-form");

        input.value = "Task";
        form.dispatchEvent(new Event("submit"));

        const deleteBtn = document.querySelector(".btn-delete");
        deleteBtn.dispatchEvent(new Event("click"));

        const items = document.querySelectorAll(".todo-item");
        expect(items.length).toBe(0);
    });
});