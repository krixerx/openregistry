/** Helpers over a service model: step names and the "what comes next" walk. */

import type { ServiceModel } from './tasksApi';

/** Step names by id, to label an incident's `activityId`. */
export function activityNames(model: ServiceModel): Map<string, string> {
  const out = new Map<string, string>();
  for (const step of model.steps) if (step.name) out.set(step.id, step.name);
  return out;
}

export interface FlowNode {
  id: string;
  name: string | null;
  /** BPMN element name: "userTask", "exclusiveGateway", "endEvent". */
  type: string;
}

export interface FlowGraph {
  nodes: Map<string, FlowNode>;
  /** Node id to the targets of its flows, in document order. */
  outgoing: Map<string, string[]>;
  /** Node id to the target of its `default=` flow. */
  defaultTarget: Map<string, string>;
  /** Node id to the subprocess it is in. */
  parentSubProcess: Map<string, string>;
}

/** Node types to list as upcoming steps. */
const STEP_TYPES = new Set([
  'userTask',
  'serviceTask',
  'sendTask',
  'receiveTask',
  'businessRuleTask',
  'scriptTask',
  'callActivity',
  'subProcess',
  'endEvent',
]);

export function flowGraph(model: ServiceModel): FlowGraph {
  const nodes = new Map<string, FlowNode>();
  const outgoing = new Map<string, string[]>();
  const defaultTarget = new Map<string, string>();
  const parentSubProcess = new Map<string, string>();
  for (const s of model.steps) {
    nodes.set(s.id, { id: s.id, name: s.name, type: s.type });
    if (s.defaultTarget) defaultTarget.set(s.id, s.defaultTarget);
    if (s.subProcess) parentSubProcess.set(s.id, s.subProcess);
  }
  for (const f of model.flows) {
    const list = outgoing.get(f.source);
    if (list) list.push(f.target);
    else outgoing.set(f.source, [f.target]);
  }
  return { nodes, outgoing, defaultTarget, parentSubProcess };
}

/**
 * The likely next steps, not certain ones: at a gateway it takes the first flow that is not the
 * default, since the default is the fallback. A subprocess counts as one step.
 */
export function nextSteps(graph: FlowGraph, fromActivityId: string, limit = 5): FlowNode[] {
  const steps: FlowNode[] = [];
  const visited = new Set<string>();
  let current: string | undefined = fromActivityId;
  let hops = 0;

  while (current && steps.length < limit && hops < 60) {
    hops += 1;

    const targets: string[] | undefined = graph.outgoing.get(current);
    if (!targets || targets.length === 0) {
      // The end inside a subprocess: go on from the subprocess itself.
      const parent: string | undefined = graph.parentSubProcess.get(current);
      if (!parent || visited.has(parent)) break;
      visited.add(parent);
      current = parent;
      continue;
    }

    let next: string;
    if (targets.length === 1) {
      next = targets[0];
    } else {
      const def = graph.defaultTarget.get(current);
      next = targets.find((t) => t !== def) ?? targets[0];
    }

    if (visited.has(next)) break; // A send-back loop.
    visited.add(next);
    current = next;

    const node = graph.nodes.get(next);
    if (node && node.name && STEP_TYPES.has(node.type)) {
      steps.push(node);
      if (node.type === 'endEvent') break;
      // The flows of a subprocess's id are those that leave it, so its inside is skipped.
    }
  }

  return steps;
}
