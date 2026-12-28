import { listTasksByInstance } from './tasksApi';

/** The first open task of a new case. Polls, because the engine may create it a moment later. */
export async function firstTaskId(
  processInstanceId: string,
  cancelled: () => boolean = () => false,
  { attempts = 10, delayMs = 500 }: { attempts?: number; delayMs?: number } = {},
): Promise<string | null> {
  for (let attempt = 1; attempt <= attempts; attempt++) {
    const tasks = await listTasksByInstance(processInstanceId);
    if (tasks.length > 0) return tasks[0].id;
    if (attempt === attempts || cancelled()) break;
    await new Promise((resolve) => setTimeout(resolve, delayMs));
  }
  return null;
}
