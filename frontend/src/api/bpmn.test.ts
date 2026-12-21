import { describe, expect, it } from 'vitest';

import { activityNames, flowGraph, nextSteps } from './bpmn';
import type { ServiceModel } from './tasksApi';

/** Start event, user task, then a gateway branching to an approved and a (default) rejected end. */
const MODEL: ServiceModel = {
  key: 'toyRegistration',
  name: 'Toy Registration',
  steps: [
    {
      id: 'StartEvent_1',
      name: 'Application received',
      type: 'startEvent',
      subProcess: null,
      defaultTarget: null,
    },
    {
      id: 'Task_Review',
      name: 'Review application',
      type: 'userTask',
      subProcess: null,
      defaultTarget: null,
    },
    {
      id: 'Gateway_Decision',
      name: 'Approved?',
      type: 'exclusiveGateway',
      subProcess: null,
      defaultTarget: 'EndEvent_Rejected',
    },
    {
      id: 'EndEvent_Approved',
      name: 'Approved',
      type: 'endEvent',
      subProcess: null,
      defaultTarget: null,
    },
    {
      id: 'EndEvent_Rejected',
      name: 'Rejected',
      type: 'endEvent',
      subProcess: null,
      defaultTarget: null,
    },
    {
      id: 'Task_Unnamed',
      name: null,
      type: 'serviceTask',
      subProcess: 'Sub_1',
      defaultTarget: null,
    },
  ],
  flows: [
    { source: 'StartEvent_1', target: 'Task_Review' },
    { source: 'Task_Review', target: 'Gateway_Decision' },
    { source: 'Gateway_Decision', target: 'EndEvent_Approved' },
    { source: 'Gateway_Decision', target: 'EndEvent_Rejected' },
  ],
};

describe('activityNames', () => {
  it('maps named steps and skips unnamed ones', () => {
    const names = activityNames(MODEL);
    expect(names.get('Task_Review')).toBe('Review application');
    expect(names.has('Task_Unnamed')).toBe(false);
  });
});

describe('flowGraph', () => {
  const graph = flowGraph(MODEL);

  it('records every step with its BPMN type', () => {
    expect(graph.nodes.get('Task_Review')).toEqual({
      id: 'Task_Review',
      name: 'Review application',
      type: 'userTask',
    });
    expect(graph.nodes.get('Gateway_Decision')?.type).toBe('exclusiveGateway');
  });

  it('builds outgoing edges in document order', () => {
    expect(graph.outgoing.get('StartEvent_1')).toEqual(['Task_Review']);
    expect(graph.outgoing.get('Gateway_Decision')).toEqual([
      'EndEvent_Approved',
      'EndEvent_Rejected',
    ]);
    expect(graph.outgoing.has('EndEvent_Approved')).toBe(false);
  });

  it('carries the default target and the enclosing subprocess', () => {
    expect(graph.defaultTarget.get('Gateway_Decision')).toBe('EndEvent_Rejected');
    expect(graph.parentSubProcess.get('Task_Unnamed')).toBe('Sub_1');
  });
});

describe('nextSteps', () => {
  const graph = flowGraph(MODEL);

  it('walks from the start through the gateway, preferring the non-default flow', () => {
    const steps = nextSteps(graph, 'StartEvent_1');
    // The gateway itself is not a human-relevant step type, so it is skipped;
    // the default (rejected) branch is the fallback path, so the walk takes
    // the explicit approval flow and stops at the end event.
    expect(steps.map((s) => s.id)).toEqual(['Task_Review', 'EndEvent_Approved']);
  });

  it('respects the limit', () => {
    const steps = nextSteps(graph, 'StartEvent_1', 1);
    expect(steps.map((s) => s.id)).toEqual(['Task_Review']);
  });

  it('returns nothing when starting at an end event', () => {
    expect(nextSteps(graph, 'EndEvent_Approved')).toEqual([]);
  });
});
