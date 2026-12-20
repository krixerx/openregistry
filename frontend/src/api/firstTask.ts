import { listTasksByInstance } from './camundaClient';

/**
 * The id of the first open task of a case. A case's first task can be created by an
 * asynchronous engine job, so it polls instead of concluding there is none.
 */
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
