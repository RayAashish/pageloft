import { db, ReadMasterDB } from './db';
import { FolderRecord } from '../types';

export interface IFolderRepository {
  saveFolder(folder: Omit<FolderRecord, 'createdAt' | 'updatedAt'> & { createdAt?: string }): Promise<FolderRecord>;
  getFolder(id: string): Promise<FolderRecord | undefined>;
  listFolders(includeDeleted?: boolean): Promise<FolderRecord[]>;
  updateFolder(id: string, updates: Partial<FolderRecord>): Promise<FolderRecord | undefined>;
  deleteFolder(id: string): Promise<void>;
}

export const STARTER_FOLDERS: Array<Pick<FolderRecord, 'id' | 'name' | 'iconKey' | 'colorHex'>> = [
  { id: 'starter-personal', name: 'Personal Development', iconKey: 'seedling', colorHex: '#10B981' },
  { id: 'starter-systems', name: 'System Design', iconKey: 'building', colorHex: '#4F46E5' },
  { id: 'starter-dsa', name: 'DSA & Algorithms', iconKey: 'tree', colorHex: '#059669' },
  { id: 'starter-engineering', name: 'Engineering Notes', iconKey: 'code', colorHex: '#D97706' },
];

export class DexieFolderRepository implements IFolderRepository {
  constructor(private database: ReadMasterDB = db) {}

  async saveFolder(
    folder: Omit<FolderRecord, 'createdAt' | 'updatedAt'> & { createdAt?: string }
  ): Promise<FolderRecord> {
    const now = new Date().toISOString();
    const record: FolderRecord = {
      ...folder,
      id: folder.id || crypto.randomUUID(),
      createdAt: folder.createdAt || now,
      updatedAt: now,
      deletedAt: folder.deletedAt ?? null,
    };
    await this.database.folders.put(record);
    return record;
  }

  async getFolder(id: string): Promise<FolderRecord | undefined> {
    const folder = await this.database.folders.get(id);
    if (!folder || folder.deletedAt) return undefined;
    return folder;
  }

  async listFolders(includeDeleted = false): Promise<FolderRecord[]> {
    const all = await this.database.folders.orderBy('createdAt').toArray();
    if (includeDeleted) return all;
    return all.filter((f) => !f.deletedAt);
  }

  async updateFolder(id: string, updates: Partial<FolderRecord>): Promise<FolderRecord | undefined> {
    const existing = await this.getFolder(id);
    if (!existing) return undefined;
    const updated: FolderRecord = {
      ...existing,
      ...updates,
      updatedAt: new Date().toISOString(),
    };
    await this.database.folders.put(updated);
    return updated;
  }

  async deleteFolder(id: string): Promise<void> {
    const now = new Date().toISOString();
    await this.database.transaction('rw', [this.database.folders, this.database.documents], async () => {
      // Collect descendant folders too
      const allFolders = await this.database.folders.toArray();
      const idsToDelete = new Set<string>([id]);
      let added = true;
      while (added) {
        added = false;
        for (const f of allFolders) {
          if (f.parentFolderId && idsToDelete.has(f.parentFolderId) && !idsToDelete.has(f.id)) {
            idsToDelete.add(f.id);
            added = true;
          }
        }
      }

      for (const fid of idsToDelete) {
        await this.database.folders.update(fid, { deletedAt: now, updatedAt: now });
      }

      // Unassign docs from deleted folders so books remain accessible in Recent
      const docs = await this.database.documents.toArray();
      for (const doc of docs) {
        if (doc.folderId && idsToDelete.has(doc.folderId)) {
          await this.database.documents.update(doc.id, { folderId: null, updatedAt: now });
        }
      }
    });
  }
}

export const folderRepository = new DexieFolderRepository();
