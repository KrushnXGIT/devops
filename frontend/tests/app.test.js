const {
    addTodo,
    toggleTodo,
    deleteTodo,
    clearCompleted,
    getFilteredTodos,
    setFilter,
    resetForTesting,
} = require("../js/app.js");

// Reset module state before each test
beforeEach(() => {
    resetForTesting();
    jest.spyOn(console, "warn").mockImplementation(() => {});
});

afterEach(() => {
    jest.restoreAllMocks();
    localStorage.clear();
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

        deleteTodo(id);
        const remaining = getFilteredTodos();
        expect(remaining.length).toBe(1);
        expect(remaining[0].text).toBe("Two");
    });

    test("clearCompleted removes only completed todos", () => {
        addTodo("Active");
        addTodo("Done");
        toggleTodo(getFilteredTodos()[1].id);

        clearCompleted();
        const remaining = getFilteredTodos();
        expect(remaining.length).toBe(1);
        expect(remaining[0].text).toBe("Active");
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

    test("ignores empty/whitespace input", () => {
        addTodo("");
        addTodo("   ");
        expect(getFilteredTodos().length).toBe(0);
    });
});