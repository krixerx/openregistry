/** Helpers over a service model: step names and the "what comes next" walk. */

import type { ServiceModel } from './tasksApi';

/** Maps every named step of a service model to its name, to label an incident's `activityId`. */
export function activityNames(model: ServiceModel): Map<string, string> {
  const out = new Map<string, string>();
  for (const step of model.steps) if (step.name) out.set(step.id, step.name);
  return out;
}

/** One flow node of a service model. */
export interface FlowNode {
  id: string;
  name: string | null;
  /** localName of the element — "userTask", "exclusiveGateway", "endEvent", … */
  type: string;
}

/** Sequence-flow graph of a BPMN model, for walking "what comes next". */
export interface FlowGraph {
  nodes: Map<string, FlowNode>;
  /** node id → target node ids of its outgoing sequence flows, in document order. */
  outgoing: Map<string, string[]>;
  /** node id → target node id of its `default=` sequence flow, when declared. */
  defaultTarget: Map<string, string>;
  /** node id → enclosing subProcess id, for elements nested in a subprocess. */
  parentSubProcess: Map<string, string>;
}

/** Node types worth showing to a human when listing upcoming steps. */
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

/** The sequence-flow graph of a service model, for the case timeline's "expected next steps". */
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
 * Walks forward from `fromActivityId` and returns up to `limit` upcoming
 * human-relevant steps (named tasks / wait states / end events).
 *
 * Branching gateways are resolved heuristically: prefer the first
 * NON-default outgoing flow (BPMN convention puts the explicit condition on
 * the main path and `default=` on the fallback — e.g. the review gateway's
 * default is the send-back loop, the conditional flow is approval). The
 * result is therefore *one likely path*, not a guarantee — the UI labels it
 * accordingly. Subprocesses are treated as a single named step.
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
      // Dead end — if we're inside a subprocess (inner end event), continue
      // from the subprocess element itself; otherwise we're done.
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

    if (visited.has(next)) break; // loop (e.g. send-back) — stop rather than spin
    visited.add(next);
    current = next;

    const node = graph.nodes.get(next);
    if (node && node.name && STEP_TYPES.has(node.type)) {
      steps.push(node);
      if (node.type === 'endEvent') break;
      // Subprocess shown as one step — skip its interior by continuing from
      // the subprocess element's own outgoing flow (handled naturally, since
      // `outgoing` for the subprocess id holds the parent-level flow).
    }
  }

  return steps;
}
