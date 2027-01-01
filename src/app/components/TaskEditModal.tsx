"use client";

import { useState, useEffect } from "react";
import type { Task } from "@/lib/tasks";

type TaskList = {
  id: string;
  title: string;
};

type Props = {
  task: Task | null;
  isOpen: boolean;
  onClose: () => void;
  onSave: (task: Task, title: string, notes: string, due: string, newListId?: string) => Promise<void>;
};

export default function TaskEditModal({ task, isOpen, onClose, onSave }: Props) {
  const [title, setTitle] = useState("");
  const [notes, setNotes] = useState("");
  const [dueDate, setDueDate] = useState("");
  const [dueTime, setDueTime] = useState("");
  const [selectedListId, setSelectedListId] = useState("");
  const [taskLists, setTaskLists] = useState<TaskList[]>([]);
  const [loadingLists, setLoadingLists] = useState(false);

  // モーダルが開かれた時（task が変わった時）にタスクの値をセット。
  // effect ではなく描画中に前回の task と比べて更新する（React 推奨の「props の変化で state を調整する」形）
  const [prevTask, setPrevTask] = useState<Task | null>(null);
  if (task !== prevTask) {
    setPrevTask(task);
    if (task) {
      setTitle(task.title);
      setNotes(task.notes || "");
      // 既存の期限を日付と時刻に分割
      if (task.due) {
        const dueDateTime = new Date(task.due);
        const year = dueDateTime.getFullYear();
        const month = String(dueDateTime.getMonth() + 1).padStart(2, '0');
        const day = String(dueDateTime.getDate()).padStart(2, '0');
        const hours = String(dueDateTime.getHours()).padStart(2, '0');
        const minutes = String(dueDateTime.getMinutes()).padStart(2, '0');
        setDueDate(`${year}-${month}-${day}`);
        setDueTime(`${hours}:${minutes}`);
      } else {
        setDueDate("");
        setDueTime("");
      }
      setSelectedListId(task.listId);
    }
  }

  // モーダルが開いた瞬間に「読み込み中」にする（取得そのものは下の effect で行う）
  const [prevIsOpen, setPrevIsOpen] = useState(false);
  if (isOpen !== prevIsOpen) {
    setPrevIsOpen(isOpen);
    if (isOpen) {
      setLoadingLists(true);
    }
  }

  // モーダルが開かれた時にタスクリストを取得（state の更新は応答を受けたコールバックの中だけで行う）
  useEffect(() => {
    if (!isOpen) return;
    fetch("/api/tasks/lists")
      .then(async (response) => {
        if (response.ok) {
          const data = await response.json();
          setTaskLists(data.lists || []);
        }
      })
      .catch((error) => {
        console.error("Failed to fetch task lists:", error);
      })
      .finally(() => {
        setLoadingLists(false);
      });
  }, [isOpen]);

  if (!isOpen || !task) return null;

  const handleSave = () => {
    if (!title.trim()) {
      alert("タスク名を入力してください");
      return;
    }

    // 日付と時刻を組み合わせてISO形式に変換
    let isoDate = task.due; // デフォルトは既存の値
    if (dueDate) {
      if (dueTime) {
        isoDate = `${dueDate}T${dueTime}:00.000Z`;
      } else {
        // 時刻が未設定の場合は23:59に設定
        isoDate = `${dueDate}T23:59:00.000Z`;
      }
    } else if (dueDate === "") {
      // 日付が空の場合は期限をクリア
      isoDate = "";
    }
    // リストが変更された場合は新しいリストIDを渡す
    const newListId = selectedListId !== task.listId ? selectedListId : undefined;

    // モーダルを即座に閉じ、保存処理はバックグラウンドで継続
    // （エラーは親コンポーネントの setError で処理される）
    onClose();
    void onSave(task, title.trim(), notes.trim(), isoDate, newListId).catch(() => {});
  };

  return (
    <div className="fixed inset-0 bg-black/20 backdrop-blur-sm flex items-center justify-center z-50 p-4">
      <div className="bg-white rounded-lg max-w-md w-full p-6">
        <div className="flex justify-between items-center mb-4">
          <h2 className="text-lg font-semibold text-gray-800">タスク編集</h2>
          <button
            onClick={onClose}
            className="text-gray-400 hover:text-gray-600"
            aria-label="閉じる"
          >
            <svg className="w-6 h-6" fill="none" viewBox="0 0 24 24" stroke="currentColor">
              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </div>

        <div className="space-y-4">
          {/* タスク種別（リスト名） */}
          <div>
            <label htmlFor="task-list" className="block text-sm font-medium text-gray-700 mb-1">
              タスク種別
            </label>
            {loadingLists ? (
              <div className="text-sm text-gray-600 bg-gray-50 px-3 py-2 rounded-lg">
                読み込み中...
              </div>
            ) : (
              <select
                id="task-list"
                value={selectedListId}
                onChange={(e) => setSelectedListId(e.target.value)}
                className="w-full px-3 py-2 border border-gray-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500 focus:border-transparent text-gray-900"
              >
                {taskLists.map((list) => (
                  <option key={list.id} value={list.id}>
                    {list.title}
                  </option>
                ))}
              </select>
            )}
          </div>

          {/* タスク内容 */}
          <div>
            <label htmlFor="task-title" className="block text-sm font-medium text-gray-700 mb-1">
              タスク内容 <span className="text-red-500">*</span>
            </label>
            <input
              id="task-title"
              type="text"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              className="w-full px-3 py-2 border border-gray-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500 focus:border-transparent text-gray-900"
              placeholder="タスク内容を入力"
            />
          </div>

          {/* 詳細 */}
          <div>
            <label htmlFor="task-notes" className="block text-sm font-medium text-gray-700 mb-1">
              詳細
            </label>
            <textarea
              id="task-notes"
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              rows={3}
              className="w-full px-3 py-2 border border-gray-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500 focus:border-transparent resize-none text-gray-900"
              placeholder="詳細を入力（任意）"
            />
          </div>

          {/* 期限日 */}
          <div>
            <label htmlFor="task-due-date" className="block text-sm font-medium text-gray-700 mb-1">
              期限日
            </label>
            <input
              id="task-due-date"
              type="date"
              value={dueDate}
              onChange={(e) => setDueDate(e.target.value)}
              className="w-full px-3 py-2 border border-gray-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500 focus:border-transparent text-gray-900"
            />
            <div className="text-xs text-gray-500 mt-1">
              空にすると期限なしになります
            </div>
          </div>

          {/* 期限時刻 */}
          {dueDate && (
            <div>
              <label htmlFor="task-due-time" className="block text-sm font-medium text-gray-700 mb-1">
                期限時刻
              </label>
              <input
                id="task-due-time"
                type="time"
                value={dueTime}
                onChange={(e) => setDueTime(e.target.value)}
                className="w-full px-3 py-2 border border-gray-300 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500 focus:border-transparent text-gray-900"
              />
              <div className="text-xs text-gray-500 mt-1">
                未入力の場合は23:59に設定されます
              </div>
            </div>
          )}
        </div>

        <div className="flex justify-end gap-3 mt-6">
          <button
            onClick={onClose}
            className="px-4 py-2 text-sm text-gray-600 hover:text-gray-800"
          >
            キャンセル
          </button>
          <button
            onClick={handleSave}
            disabled={!title.trim()}
            className="px-4 py-2 bg-blue-600 text-white text-sm rounded-lg hover:bg-blue-700 disabled:opacity-50 disabled:cursor-not-allowed"
          >
            保存
          </button>
        </div>
      </div>
    </div>
  );
}