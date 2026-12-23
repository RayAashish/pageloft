import { documentRepository, folderRepository } from '../storage';
import { DocumentRecord, DocumentType, DocumentPosition, FolderRecord } from '../types';
import { githubService } from './github-service';
import { parseGitHubUrl } from '../reader-core/markdown/github-resolver';
import { SAMPLE_SYSTEM_DESIGN_MD } from './sample-doc';
import { convertFileBytesToPdf, getExtension } from '../reader-core/converter/document-converter';
import { recordSyncTombstone } from './google-drive-sync';

/**
 * Computes a SHA-256 hex hash from an ArrayBuffer, Uint8Array, or UTF-8 string.
 */
export async function calculateSha256(data: ArrayBuffer | Uint8Array | string): Promise<string> {
  let bytes: Uint8Array;
  if (typeof data === 'string') {
    bytes = new TextEncoder().encode(data);
  } else if (data instanceof Uint8Array) {
    bytes = data;
  } else {
    bytes = new Uint8Array(data);
  }
  const buffer = new ArrayBuffer(bytes.byteLength);
  new Uint8Array(buffer).set(bytes);
  const hashBuffer = await crypto.subtle.digest('SHA-256', buffer);
  const hashArray = Array.from(new Uint8Array(hashBuffer));
  return hashArray.map((b) => b.toString(16).padStart(2, '0')).join('');
}

export interface ImportLocalOptions {
  folderId?: string | null;
  convertMarkdownToPdf?: boolean;
}

export class LibraryService {
  /**
   * Imports any supported document (PDF, DOCX, DOC, RTF, EPUB, DRM-free Apple Books .ibooks,
   * Markdown, HTML, TXT/Code, PNG/JPG/WEBP) into IndexedDB.
   * Non-PDF formats (and local Markdown when convertMarkdownToPdf=true) are automatically
   * converted into uniform paginated A4 PDFs via PageLoft's client-side engine.
   */
  async importLocalFile(file: File, options?: ImportLocalOptions): Promise<DocumentRecord> {
    const ext = getExtension(file.name);
    const convertMd = options?.convertMarkdownToPdf ?? true;
    const isMarkdownFile =
      ext === 'md' || ext === 'markdown' || file.type.includes('markdown');

    if (isMarkdownFile && !convertMd) {
      const blobData = await file.text();
      const hash = await calculateSha256(blobData);
      const existing = await documentRepository.findByHash(hash);
      if (existing) return existing;

      const docId = crypto.randomUUID();
      const now = new Date().toISOString();
      const title = file.name.replace(/\.[^/.]+$/, '') || 'Markdown Document';
      const docRecord: DocumentRecord = {
        id: docId,
        type: 'md',
        source: 'local',
        hash,
        title,
        fileName: file.name,
        fileSize: file.size,
        mimeType: 'text/markdown',
        folderId: options?.folderId ?? null,
        lastReadTime: Date.now(),
        createdAt: now,
        updatedAt: now,
        metadata: { fileSize: file.size, sourceFormat: 'MD' },
      };
      return documentRepository.saveDocument(docRecord, blobData);
    }

    const rawBytes = new Uint8Array(await file.arrayBuffer());
    const converted = await convertFileBytesToPdf(rawBytes, file.name, file.type);

    const exactBuf = new ArrayBuffer(converted.pdfBytes.byteLength);
    new Uint8Array(exactBuf).set(converted.pdfBytes);

    const hash = await calculateSha256(converted.pdfBytes);
    const existing = await documentRepository.findByHash(hash);
    if (existing) {
      if (options?.folderId && existing.folderId !== options.folderId) {
        await documentRepository.assignFolder(existing.id, options.folderId);
        return (await documentRepository.getDocument(existing.id)) || existing;
      }
      return existing;
    }

    const docId = crypto.randomUUID();
    const now = new Date().toISOString();
    const type: DocumentType = 'pdf';

    const docRecord: DocumentRecord = {
      id: docId,
      type,
      source: 'local',
      hash,
      title: converted.title,
      fileName: converted.sourceFormat === 'PDF' ? file.name : `${converted.title}.pdf`,
      fileSize: exactBuf.byteLength,
      mimeType: 'application/pdf',
      folderId: options?.folderId ?? null,
      lastReadTime: Date.now(),
      createdAt: now,
      updatedAt: now,
      metadata: {
        fileSize: exactBuf.byteLength,
        totalPages: converted.pageCount,
        sourceFormat: converted.sourceFormat,
      },
    };

    return documentRepository.saveDocument(docRecord, exactBuf);
  }

  /**
   * Imports a Markdown file directly from a GitHub repository URL.
   */
  async importFromGitHub(githubUrl: string, folderId?: string | null): Promise<DocumentRecord> {
    const repoRef = parseGitHubUrl(githubUrl);
    if (!repoRef) {
      throw new Error('Invalid GitHub URL. Expected format: https://github.com/owner/repo or file link.');
    }

    let branch = repoRef.branch;
    let filePath = repoRef.path;

    if (branch === 'HEAD' || !branch) {
      const info = await githubService.getRepoInfo(repoRef.owner, repoRef.repo);
      branch = info.defaultBranch;
    }

    if (!filePath) {
      filePath = 'README.md';
    }

    const { content, sha } = await githubService.fetchRawFile(repoRef.owner, repoRef.repo, branch, filePath);
    const hash = await calculateSha256(content);

    const existing = await documentRepository.findByHash(hash);
    if (existing) {
      return existing;
    }

    const docId = crypto.randomUUID();
    const now = new Date().toISOString();
    const fileName = filePath.split('/').pop() || 'README.md';
    const title = `${repoRef.repo} / ${fileName}`;

    const docRecord: DocumentRecord = {
      id: docId,
      type: 'md',
      source: 'github',
      hash,
      title,
      fileName,
      fileSize: new TextEncoder().encode(content).length,
      mimeType: 'text/markdown',
      folderId: folderId ?? null,
      lastReadTime: Date.now(),
      createdAt: now,
      updatedAt: now,
      metadata: {
        sourceFormat: 'MD',
        github: {
          owner: repoRef.owner,
          repo: repoRef.repo,
          branch,
          path: filePath,
          commitSha: sha,
          rawUrl: `https://raw.githubusercontent.com/${repoRef.owner}/${repoRef.repo}/${branch}/${filePath}`,
          lastCheckedAt: now,
          remoteModified: false,
        },
      },
    };

    return documentRepository.saveDocument(docRecord, content);
  }

  /**
   * Imports a built-in technical sample document for instant onboarding.
   */
  async importSampleDocument(): Promise<DocumentRecord> {
    const content = SAMPLE_SYSTEM_DESIGN_MD;
    const hash = await calculateSha256(content);

    const existing = await documentRepository.findByHash(hash);
    if (existing) {
      return existing;
    }

    const docId = crypto.randomUUID();
    const now = new Date().toISOString();

    const docRecord: DocumentRecord = {
      id: docId,
      type: 'md',
      source: 'local',
      hash,
      title: 'System Design: Distributed Cache & Virtual Memory',
      fileName: 'system-design-primer.md',
      fileSize: new TextEncoder().encode(content).length,
      mimeType: 'text/markdown',
      lastReadTime: Date.now(),
      createdAt: now,
      updatedAt: now,
      metadata: {
        sourceFormat: 'MD',
        fileSize: new TextEncoder().encode(content).length,
      },
    };

    return documentRepository.saveDocument(docRecord, content);
  }

  async savePosition(docId: string, position: DocumentPosition): Promise<void> {
    await documentRepository.updatePosition(docId, position);
  }

  async getLibraryDocuments(): Promise<DocumentRecord[]> {
    return documentRepository.listDocuments();
  }

  async assignDocumentFolder(docId: string, folderId: string | null): Promise<void> {
    await documentRepository.assignFolder(docId, folderId);
  }

  async removeDocument(docId: string): Promise<void> {
    recordSyncTombstone('deletedDocuments', docId);
    await documentRepository.deleteDocument(docId, true);
  }

  async getFolders(): Promise<FolderRecord[]> {
    return folderRepository.listFolders();
  }

  async createFolder(
    name: string,
    iconKey = 'book',
    colorHex = '#4F46E5',
    parentFolderId?: string | null
  ): Promise<FolderRecord> {
    return folderRepository.saveFolder({
      id: crypto.randomUUID(),
      name: name.trim(),
      iconKey,
      colorHex,
      parentFolderId: parentFolderId ?? null,
    });
  }

  async updateFolder(id: string, updates: Partial<FolderRecord>): Promise<FolderRecord | undefined> {
    return folderRepository.updateFolder(id, updates);
  }

  async removeFolder(folderId: string): Promise<void> {
    recordSyncTombstone('deletedFolders', folderId);
    await folderRepository.deleteFolder(folderId);
  }
}

export const libraryService = new LibraryService();
