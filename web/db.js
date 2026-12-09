/**
 * Browser-local persistence using IndexedDB for FeatureIQ session history and baseline profiles.
 * Zero external database or cloud backend required.
 */

const DB_NAME = "featureiq_browser_db";
const DB_VERSION = 1;

function openDb() {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === "undefined") {
      reject(new Error("IndexedDB unavailable"));
      return;
    }
    let settled = false;
    const timer = setTimeout(() => {
      if (!settled) {
        settled = true;
        reject(new Error("IndexedDB open timed out"));
      }
    }, 1500);
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains("sessions")) {
        const sStore = db.createObjectStore("sessions", { keyPath: "sessionId" });
        sStore.createIndex("by_updated", "updatedAtMillis", { unique: false });
        sStore.createIndex("by_origin", "dataOrigin", { unique: false });
      }
      if (!db.objectStoreNames.contains("baselines")) {
        const bStore = db.createObjectStore("baselines", { keyPath: "profileId" });
        bStore.createIndex("by_recorded", "recordedAtMillis", { unique: false });
      }
    };
    req.onsuccess = () => {
      clearTimeout(timer);
      if (!settled) {
        settled = true;
        resolve(req.result);
      } else {
        req.result.close();
      }
    };
    req.onerror = () => {
      clearTimeout(timer);
      if (!settled) {
        settled = true;
        reject(req.error || new Error("Failed to open IndexedDB"));
      }
    };
    req.onblocked = () => {
      clearTimeout(timer);
      if (!settled) {
        settled = true;
        reject(new Error("IndexedDB blocked"));
      }
    };
  });
}

export async function upsertSession(record) {
  try {
    const db = await openDb();
    await new Promise((resolve, reject) => {
      const tx = db.transaction("sessions", "readwrite");
      tx.objectStore("sessions").put(record);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    db.close();
    return true;
  } catch (_) {
    return false;
  }
}

export async function listSessions(originFilter = "ALL", limit = 50) {
  try {
    const db = await openDb();
    const rows = await new Promise((resolve, reject) => {
      const tx = db.transaction("sessions", "readonly");
      const req = tx.objectStore("sessions").getAll();
      req.onsuccess = () => resolve(req.result || []);
      req.onerror = () => reject(req.error);
    });
    db.close();
    const filtered = originFilter && originFilter !== "ALL"
      ? rows.filter((r) => r.dataOrigin === originFilter)
      : rows;
    filtered.sort((a, b) => (b.updatedAtMillis || 0) - (a.updatedAtMillis || 0));
    return filtered.slice(0, limit);
  } catch (_) {
    return [];
  }
}

export async function clearSessions() {
  try {
    const db = await openDb();
    await new Promise((resolve, reject) => {
      const tx = db.transaction("sessions", "readwrite");
      tx.objectStore("sessions").clear();
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    db.close();
    return true;
  } catch (_) {
    return false;
  }
}

export async function saveBaseline(profile) {
  try {
    const db = await openDb();
    await new Promise((resolve, reject) => {
      const tx = db.transaction("baselines", "readwrite");
      tx.objectStore("baselines").put(profile);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    db.close();
    return true;
  } catch (_) {
    return false;
  }
}

export async function listBaselines() {
  try {
    const db = await openDb();
    const rows = await new Promise((resolve, reject) => {
      const tx = db.transaction("baselines", "readonly");
      const req = tx.objectStore("baselines").getAll();
      req.onsuccess = () => resolve(req.result || []);
      req.onerror = () => reject(req.error);
    });
    db.close();
    rows.sort((a, b) => (b.recordedAtMillis || 0) - (a.recordedAtMillis || 0));
    return rows;
  } catch (_) {
    return [];
  }
}

export async function deleteBaseline(profileId) {
  try {
    const db = await openDb();
    await new Promise((resolve, reject) => {
      const tx = db.transaction("baselines", "readwrite");
      tx.objectStore("baselines").delete(profileId);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    db.close();
    return true;
  } catch (_) {
    return false;
  }
}
