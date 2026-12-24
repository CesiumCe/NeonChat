// IndexedDB Storage Layer for NeonChat-iOS PWA
// Stores large archives (10MB+), notebooks, sessions, cross-session digests, and settings locally.

const DB_NAME = 'NeonChatPWA_DB';
const DB_VERSION = 1;

class NeonDB {
  constructor() {
    this.db = null;
  }

  async open() {
    if (this.db) return this.db;
    return new Promise((resolve, reject) => {
      const req = indexedDB.open(DB_NAME, DB_VERSION);
      req.onupgradeneeded = (e) => {
        const db = e.target.result;
        if (!db.objectStoreNames.contains('kv')) {
          db.createObjectStore('kv', { keyPath: 'key' });
        }
        if (!db.objectStoreNames.contains('notebooks')) {
          db.createObjectStore('notebooks', { keyPath: 'id' });
        }
        if (!db.objectStoreNames.contains('sessions')) {
          const store = db.createObjectStore('sessions', { keyPath: 'id' });
          store.createIndex('notebookId', 'notebookId', { unique: false });
        }
        if (!db.objectStoreNames.contains('archives')) {
          const store = db.createObjectStore('archives', { keyPath: 'id' });
          store.createIndex('notebookId', 'notebookId', { unique: false });
        }
      };
      req.onsuccess = () => {
        this.db = req.result;
        resolve(this.db);
      };
      req.onerror = () => reject(req.error);
    });
  }

  async _tx(storeName, mode, fn) {
    const db = await this.open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(storeName, mode);
      const store = tx.objectStore(storeName);
      const res = fn(store);
      tx.oncomplete = () => resolve(res && res.result !== undefined ? res.result : res);
      tx.onerror = () => reject(tx.error);
    });
  }

  async getKV(key, fallback = null) {
    const db = await this.open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('kv', 'readonly');
      const req = tx.objectStore('kv').get(key);
      req.onsuccess = () => resolve(req.result ? req.result.value : fallback);
      req.onerror = () => reject(req.error);
    });
  }

  async setKV(key, value) {
    return this._tx('kv', 'readwrite', (s) => s.put({ key, value }));
  }

  async getAll(storeName) {
    const db = await this.open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(storeName, 'readonly');
      const req = tx.objectStore(storeName).getAll();
      req.onsuccess = () => resolve(req.result || []);
      req.onerror = () => reject(req.error);
    });
  }

  async getByIndex(storeName, indexName, value) {
    const db = await this.open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(storeName, 'readonly');
      const req = tx.objectStore(storeName).index(indexName).getAll(value);
      req.onsuccess = () => resolve(req.result || []);
      req.onerror = () => reject(req.error);
    });
  }

  async put(storeName, item) {
    return this._tx(storeName, 'readwrite', (s) => s.put(item));
  }

  async delete(storeName, key) {
    return this._tx(storeName, 'readwrite', (s) => s.delete(key));
  }

  async replaceArchivesForNotebook(notebookId, chunks) {
    const existing = await this.getByIndex('archives', 'notebookId', notebookId);
    const db = await this.open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('archives', 'readwrite');
      const store = tx.objectStore('archives');
      for (const item of existing) {
        store.delete(item.id);
      }
      for (const ch of chunks) {
        store.put(ch);
      }
      tx.oncomplete = () => resolve(chunks.length);
      tx.onerror = () => reject(tx.error);
    });
  }

  async appendArchivesForNotebook(chunks) {
    const db = await this.open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction('archives', 'readwrite');
      const store = tx.objectStore('archives');
      for (const ch of chunks) {
        store.put(ch);
      }
      tx.oncomplete = () => resolve(chunks.length);
      tx.onerror = () => reject(tx.error);
    });
  }

  async exportAll(options = {}) {
    const includeApiKey = options.includeApiKey !== false;
    const [rawSettings, notebooks, sessions, archives] = await Promise.all([
      this.getKV('settings', null),
      this.getAll('notebooks'),
      this.getAll('sessions'),
      this.getAll('archives'),
    ]);
    const settings = rawSettings
      ? { ...rawSettings, apiKey: includeApiKey ? rawSettings.apiKey : '' }
      : null;
    return {
      format: 'neonchat-ios-pwa-backup',
      version: 1,
      exportedAt: new Date().toISOString(),
      includesApiKey: includeApiKey,
      settings,
      notebooks,
      sessions,
      archives,
    };
  }

  async importAll(data) {
    if (!data || data.format !== 'neonchat-ios-pwa-backup') {
      throw new Error('无效的 NeonChat 备份包格式');
    }
    const db = await this.open();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(['kv', 'notebooks', 'sessions', 'archives'], 'readwrite');
      if (data.settings) {
        tx.objectStore('kv').put({ key: 'settings', value: data.settings });
      }
      if (Array.isArray(data.notebooks)) {
        const nbStore = tx.objectStore('notebooks');
        nbStore.clear();
        for (const nb of data.notebooks) nbStore.put(nb);
      }
      if (Array.isArray(data.sessions)) {
        const sStore = tx.objectStore('sessions');
        sStore.clear();
        for (const s of data.sessions) sStore.put(s);
      }
      if (Array.isArray(data.archives)) {
        const aStore = tx.objectStore('archives');
        aStore.clear();
        for (const a of data.archives) aStore.put(a);
      }
      tx.oncomplete = () => resolve(true);
      tx.onerror = () => reject(tx.error);
    });
  }
}

window.neonDB = new NeonDB();
