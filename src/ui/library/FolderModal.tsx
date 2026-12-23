import React, { useState } from 'react';
import { X, FolderPlus } from 'lucide-react';
import { FolderRecord } from '../../types';

export const FOLDER_ICONS: Array<{ key: string; emoji: string; label: string }> = [
  { key: 'folder', emoji: '📁', label: 'Folder' },
  { key: 'book', emoji: '📚', label: 'Books' },
  { key: 'seedling', emoji: '🌱', label: 'Growth' },
  { key: 'building', emoji: '🏛️', label: 'Systems' },
  { key: 'tree', emoji: '🌲', label: 'DSA' },
  { key: 'code', emoji: '💻', label: 'Code' },
  { key: 'coffee', emoji: '☕', label: 'Java' },
  { key: 'rocket', emoji: '🚀', label: 'Projects' },
  { key: 'brain', emoji: '🧠', label: 'AI / ML' },
  { key: 'flask', emoji: '🧪', label: 'Research' },
  { key: 'star', emoji: '⭐', label: 'Starred' },
  { key: 'bookmark', emoji: '🔖', label: 'Exam' },
];

export const FOLDER_COLORS = [
  '#4F46E5',
  '#10B981',
  '#DE532E',
  '#0369A1',
  '#BC175C',
  '#D97706',
  '#7C3AED',
  '#0D9488',
];

export function getFolderEmoji(iconKey?: string): string {
  return FOLDER_ICONS.find((i) => i.key === iconKey)?.emoji ?? '📁';
}

interface Props {
  isOpen: boolean;
  initialFolder?: FolderRecord | null;
  parentFolderName?: string;
  onSave: (name: string, iconKey: string, colorHex: string) => Promise<void>;
  onClose: () => void;
}

export const FolderModal: React.FC<Props> = ({
  isOpen,
  initialFolder,
  parentFolderName,
  onSave,
  onClose,
}) => {
  const [name, setName] = useState(initialFolder?.name || '');
  const [iconKey, setIconKey] = useState(initialFolder?.iconKey || 'book');
  const [colorHex, setColorHex] = useState(initialFolder?.colorHex || FOLDER_COLORS[0]);
  const [saving, setSaving] = useState(false);

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim()) return;
    setSaving(true);
    try {
      await onSave(name.trim(), iconKey, colorHex);
      onClose();
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-sm p-3 sm:p-4">
      <form
        onSubmit={handleSubmit}
        className="bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 rounded-2xl shadow-2xl max-w-md w-full overflow-hidden animate-in fade-in zoom-in-95 duration-150"
      >
        <div className="flex items-center justify-between px-5 py-4 border-b border-gray-100 dark:border-zinc-800">
          <div className="flex items-center gap-2">
            <FolderPlus className="w-4 h-4 text-amber-500" />
            <h3 className="font-bold text-sm text-gray-900 dark:text-zinc-100">
              {initialFolder
                ? 'Edit Study Folder'
                : parentFolderName
                ? `New Subfolder in "${parentFolderName}"`
                : 'New Study Folder'}
            </h3>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="p-1.5 rounded-lg text-gray-400 hover:bg-gray-100 dark:hover:bg-zinc-800"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5 space-y-4">
          <div>
            <label className="block text-xs font-semibold text-gray-700 dark:text-zinc-300 mb-1.5">
              Folder Name
            </label>
            <input
              type="text"
              autoFocus
              required
              placeholder="e.g. Distributed Systems"
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="w-full px-3 py-2 text-sm bg-gray-50 dark:bg-zinc-800 border border-gray-200 dark:border-zinc-700 rounded-xl focus:outline-none focus:ring-2 focus:ring-amber-500/40"
            />
          </div>

          <div>
            <label className="block text-xs font-semibold text-gray-700 dark:text-zinc-300 mb-1.5">
              Logo / Emoji
            </label>
            <div className="grid grid-cols-6 gap-1.5">
              {FOLDER_ICONS.map((ic) => (
                <button
                  key={ic.key}
                  type="button"
                  onClick={() => setIconKey(ic.key)}
                  title={ic.label}
                  className={`py-2 rounded-xl text-base flex items-center justify-center border transition-all ${
                    iconKey === ic.key
                      ? 'border-amber-500 bg-amber-50 dark:bg-amber-950/40 ring-2 ring-amber-500/30'
                      : 'border-gray-200 dark:border-zinc-800 hover:bg-gray-50 dark:hover:bg-zinc-800'
                  }`}
                >
                  {ic.emoji}
                </button>
              ))}
            </div>
          </div>

          <div>
            <label className="block text-xs font-semibold text-gray-700 dark:text-zinc-300 mb-1.5">
              Accent Color
            </label>
            <div className="flex flex-wrap gap-2">
              {FOLDER_COLORS.map((hex) => (
                <button
                  key={hex}
                  type="button"
                  onClick={() => setColorHex(hex)}
                  style={{ backgroundColor: hex }}
                  className={`w-7 h-7 rounded-full border-2 transition-transform ${
                    colorHex === hex
                      ? 'border-gray-900 dark:border-white scale-115'
                      : 'border-transparent hover:scale-105'
                  }`}
                />
              ))}
            </div>
          </div>
        </div>

        <div className="px-5 py-3.5 border-t border-gray-100 dark:border-zinc-800 flex items-center justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            className="px-3.5 py-1.5 text-xs font-medium rounded-xl text-gray-600 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={saving || !name.trim()}
            className="px-4 py-1.5 text-xs font-semibold rounded-xl bg-amber-500 hover:bg-amber-600 text-white disabled:opacity-50"
          >
            {saving ? 'Saving...' : initialFolder ? 'Save Changes' : 'Create Folder'}
          </button>
        </div>
      </form>
    </div>
  );
};
