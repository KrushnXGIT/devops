const STORAGE_KEY = "vanilla-todos";
const STORAGE_VERSION = 1;

function isStorageAvailable() {
    try {
        const testKey = "__storage_test__";
        localStorage.setItem(testKey, testKey);
        localStorage.removeItem(testKey);
        return true;
    } catch (err) {
        return false;
    }
}

function loadTodos() {
    if (!isStorageAvailable()) {
        return [];
    }

    try {
        const raw = localStorage.getItem(STORAGE_KEY);
        if (!raw) return [];

        const parsed = JSON.parse(raw);

        // Handle versioned payloads
        if (parsed && parsed.version === STORAGE_VERSION && Array.isArray(parsed.data)) {
            return parsed.data;
        }

        // Backwards-compat: plain array (pre-versioning)
        if (Array.isArray(parsed)) {
            return parsed;
        }

        return [];
    } catch (err) {
        console.warn("Failed to load todos from localStorage", err);
        return [];
    }
}

function saveTodos(todos) {
    if (!isStorageAvailable()) {
        return false;
    }

    try {
        const payload = {
            version: STORAGE_VERSION,
            data: todos,
            updatedAt: Date.now(),
        };
        localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
        return true;
    } catch (err) {
        console.warn("Failed to save todos to localStorage", err);
        return false;
    }
}

function clearStorage() {
    if (!isStorageAvailable()) {
        return false;
    }
    try {
        localStorage.removeItem(STORAGE_KEY);
        return true;
    } catch (err) {
        console.warn("Failed to clear localStorage", err);
        return false;
    }
}

module.exports = {
    STORAGE_KEY,
    STORAGE_VERSION,
    loadTodos,
    saveTodos,
    clearStorage,
    isStorageAvailable,
};