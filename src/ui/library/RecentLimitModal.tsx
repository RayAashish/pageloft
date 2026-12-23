import React, { useState, useEffect } from 'react';
import { X, SlidersHorizontal } from 'lucide-react';

interface Props {
  isOpen: boolean;
  currentLimit: number;
  onSave: (limit: number) => void;
  onClose: () => void;
}

const PRESETS = [3, 5, 7, 15, 30, 50];

export const RecentLimitModal: React.FC<Props> = ({
  isOpen,
  currentLimit,
  onSave,
  onClose,
}) => {
  const [value, setValue] = useState(currentLimit);

  useEffect(() => {
    if (isOpen) setValue(currentLimit);
  }, [isOpen, currentLimit]);

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-sm p-3 sm:p-4">
      <div className="bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 rounded-2xl shadow-2xl max-w-sm w-full overflow-hidden animate-in fade-in zoom-in-95 duration-150">
        <div className="flex items-center justify-between px-5 py-4 border-b border-gray-100 dark:border-zinc-800">
          <div className="flex items-center gap-2">
            <SlidersHorizontal className="w-4 h-4 text-amber-500" />
            <h3 className="font-bold text-sm text-gray-900 dark:text-zinc-100">
              Recent Books Display Limit
            </h3>
          </div>
          <button
            onClick={onClose}
            className="p-1 rounded-lg text-gray-400 hover:bg-gray-100 dark:hover:bg-zinc-800"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5 space-y-4">
          <div className="flex items-baseline justify-between">
            <span className="text-xs text-gray-500 dark:text-zinc-400">
              Show most recently read books:
            </span>
            <span className="text-2xl font-extrabold text-amber-600 dark:text-amber-400 tabular-nums">
              {value}
            </span>
          </div>

          <input
            type="range"
            min={1}
            max={50}
            value={value}
            onChange={(e) => setValue(Number(e.target.value))}
            className="w-full accent-amber-500 cursor-pointer"
          />

          <div className="flex justify-between text-[10px] text-gray-400 font-mono">
            <span>1</span>
            <span>Default: 7</span>
            <span>50</span>
          </div>

          <div className="flex flex-wrap gap-1.5 pt-1">
            {PRESETS.map((p) => (
              <button
                key={p}
                onClick={() => setValue(p)}
                className={`px-2.5 py-1 rounded-lg text-xs font-semibold transition-colors ${
                  value === p
                    ? 'bg-amber-500 text-white'
                    : 'bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-300 hover:bg-gray-200 dark:hover:bg-zinc-700'
                }`}
              >
                {p}
              </button>
            ))}
          </div>
        </div>

        <div className="px-5 py-3.5 border-t border-gray-100 dark:border-zinc-800 flex items-center justify-end gap-2">
          <button
            onClick={onClose}
            className="px-3 py-1.5 text-xs font-medium rounded-xl text-gray-600 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800"
          >
            Cancel
          </button>
          <button
            onClick={() => {
              onSave(Math.min(50, Math.max(1, value)));
              onClose();
            }}
            className="px-4 py-1.5 text-xs font-semibold rounded-xl bg-amber-500 hover:bg-amber-600 text-white"
          >
            Apply Limit
          </button>
        </div>
      </div>
    </div>
  );
};
