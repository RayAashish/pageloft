import { create } from 'zustand';
import { DocumentRecord, FolderRecord } from '../types';
import { ImportLocalOptions, libraryService } from '../services/library-service';

interface LibraryState {
  documents: DocumentRecord[];
  folders: FolderRecord[];
  currentFolderId: string | null;
  isLoading: boolean;
  isImporting: boolean;
  error: string | null;
  setCurrentFolderId: (folderId: string | null) => void;
  loadDocuments: () => Promise<void>;
  importFile: (file: File, options?: ImportLocalOptions) => Promise<DocumentRecord>;
  importGitHub: (url: string, folderId?: string | null) => Promise<DocumentRecord>;
  importSample: () => Promise<DocumentRecord>;
  deleteDocument: (id: string) => Promise<void>;
  moveDocumentToFolder: (docId: string, folderId: string | null) => Promise<void>;
  createFolder: (name: string, iconKey?: string, colorHex?: string, parentFolderId?: string | null) => Promise<FolderRecord>;
  updateFolder: (id: string, updates: Partial<FolderRecord>) => Promise<void>;
  deleteFolder: (id: string) => Promise<void>;
  clearError: () => void;
}

export const useLibraryStore = create<LibraryState>((set, get) => ({
  documents: [],
  folders: [],
  currentFolderId: null,
  isLoading: false,
  isImporting: false,
  error: null,

  setCurrentFolderId: (currentFolderId) => set({ currentFolderId }),

  loadDocuments: async () => {
    set({ isLoading: true, error: null });
    try {
      const [documents, folders] = await Promise.all([
        libraryService.getLibraryDocuments(),
        libraryService.getFolders(),
      ]);
      set({ documents, folders, isLoading: false });
    } catch (err: unknown) {
      set({
        isLoading: false,
        error: err instanceof Error ? err.message : 'Failed to load library',
      });
    }
  },

  importFile: async (file: File, options?: ImportLocalOptions) => {
    set({ isImporting: true, error: null });
    try {
      const doc = await libraryService.importLocalFile(file, {
        folderId: options?.folderId !== undefined ? options.folderId : get().currentFolderId,
        convertMarkdownToPdf: options?.convertMarkdownToPdf,
      });
      await get().loadDocuments();
      set({ isImporting: false });
      return doc;
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Failed to import file';
      set({ isImporting: false, error: msg });
      throw err;
    }
  },

  importGitHub: async (url: string, folderId?: string | null) => {
    set({ isImporting: true, error: null });
    try {
      const doc = await libraryService.importFromGitHub(
        url,
        folderId !== undefined ? folderId : get().currentFolderId
      );
      await get().loadDocuments();
      set({ isImporting: false });
      return doc;
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Failed to import from GitHub';
      set({ isImporting: false, error: msg });
      throw err;
    }
  },

  importSample: async () => {
    set({ isImporting: true, error: null });
    try {
      const doc = await libraryService.importSampleDocument();
      await get().loadDocuments();
      set({ isImporting: false });
      return doc;
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : 'Failed to import sample';
      set({ isImporting: false, error: msg });
      throw err;
    }
  },

  deleteDocument: async (id: string) => {
    try {
      await libraryService.removeDocument(id);
      await get().loadDocuments();
    } catch (err: unknown) {
      set({ error: err instanceof Error ? err.message : 'Failed to delete document' });
    }
  },

  moveDocumentToFolder: async (docId: string, folderId: string | null) => {
    try {
      await libraryService.assignDocumentFolder(docId, folderId);
      await get().loadDocuments();
    } catch (err: unknown) {
      set({ error: err instanceof Error ? err.message : 'Failed to move document' });
    }
  },

  createFolder: async (name, iconKey = 'book', colorHex = '#4F46E5', parentFolderId = null) => {
    const folder = await libraryService.createFolder(name, iconKey, colorHex, parentFolderId);
    await get().loadDocuments();
    return folder;
  },

  updateFolder: async (id, updates) => {
    await libraryService.updateFolder(id, updates);
    await get().loadDocuments();
  },

  deleteFolder: async (id) => {
    if (get().currentFolderId === id) {
      set({ currentFolderId: null });
    }
    await libraryService.removeFolder(id);
    await get().loadDocuments();
  },

  clearError: () => set({ error: null }),
}));
