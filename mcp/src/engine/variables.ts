// Turns plain values into typed engine variables. The schema decides the type, because the value
// alone does not show an Integer from a Double, for example.

export interface JsonSchema {
  type?: string;
  properties?: Record<string, JsonSchema>;
}

export interface CamundaVariable {
  value: unknown;
  type: string;
}

export function toCamundaVariables(
  variables: Record<string, unknown>,
  schema?: JsonSchema,
): Record<string, CamundaVariable> {
  const out: Record<string, CamundaVariable> = {};
  const props = schema?.properties ?? {};
  for (const [name, value] of Object.entries(variables)) {
    out[name] = encodeVariable(value, props[name]);
  }
  return out;
}

function encodeVariable(value: unknown, propSchema?: JsonSchema): CamundaVariable {
  const t = propSchema?.type;
  if (t === 'string') return { value, type: 'String' };
  if (t === 'integer') return { value, type: 'Integer' };
  if (t === 'number') return { value, type: 'Double' };
  if (t === 'boolean') return { value, type: 'Boolean' };
  if (t === 'array' || t === 'object') {
    return { value: JSON.stringify(value), type: 'Json' };
  }
  if (typeof value === 'string') return { value, type: 'String' };
  if (typeof value === 'boolean') return { value, type: 'Boolean' };
  if (typeof value === 'number') {
    return { value, type: Number.isInteger(value) ? 'Integer' : 'Double' };
  }
  if (Array.isArray(value) || (typeof value === 'object' && value !== null)) {
    return { value: JSON.stringify(value), type: 'Json' };
  }
  return { value, type: 'String' };
}

/**
 * Sends a list the caller left out as an empty one, as the portal does, because a gateway fails on
 * a variable that was never set. Not for drafts.
 */
export function withEmptyLists(
  variables: Record<string, unknown>,
  schema?: JsonSchema,
): Record<string, unknown> {
  const out = { ...variables };
  for (const [name, prop] of Object.entries(schema?.properties ?? {})) {
    if (prop.type === 'array' && out[name] === undefined) out[name] = [];
  }
  return out;
}
