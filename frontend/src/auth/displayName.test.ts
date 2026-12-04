import { describe, expect, it } from 'vitest';
import { displayNameOf } from './displayName';

describe('displayNameOf', () => {
  it('shows the given name with its own capitalisation', () => {
    expect(displayNameOf({ given_name: 'Mari', name: 'Mari Maasikas' }, 'mari')).toBe('Mari');
  });

  it('falls back to the full name, then to the username', () => {
    expect(displayNameOf({ name: 'Bart Simpson' }, 'bart')).toBe('Bart Simpson');
    expect(displayNameOf({ given_name: '  ' }, 'bart')).toBe('bart');
    expect(displayNameOf(undefined, 'bart')).toBe('bart');
  });
});
