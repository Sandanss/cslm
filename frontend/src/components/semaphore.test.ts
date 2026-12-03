import { describe, expect, it } from 'vitest';
import type { SemaphoreStatus } from '../types';
import { SEMAPHORE_COLORS, SEMAPHORE_ICONS, SEMAPHORE_LABELS } from './semaphore';

const ALL_STATUSES: SemaphoreStatus[] = ['GREEN', 'YELLOW', 'ORANGE', 'RED', 'EXPIRED'];

describe('semaphore maps', () => {
  it.each(ALL_STATUSES)('defines a color for %s', (status) => {
    expect(SEMAPHORE_COLORS[status]).toMatch(/^#[0-9a-f]{6}$/i);
  });

  it.each(ALL_STATUSES)('defines an icon for %s', (status) => {
    expect(SEMAPHORE_ICONS[status]).toBeTruthy();
  });

  it.each(ALL_STATUSES)('defines a Spanish label for %s', (status) => {
    expect(SEMAPHORE_LABELS[status]).toBeTruthy();
  });

  it('gives every status a distinct color', () => {
    const colors = ALL_STATUSES.map((status) => SEMAPHORE_COLORS[status]);
    expect(new Set(colors).size).toBe(ALL_STATUSES.length);
  });

  it('uses the expected icon/label for the critical statuses', () => {
    expect(SEMAPHORE_ICONS.RED).toBe('🔴');
    expect(SEMAPHORE_LABELS.RED).toBe('Crítico');
    expect(SEMAPHORE_ICONS.EXPIRED).toBe('⚫');
    expect(SEMAPHORE_LABELS.EXPIRED).toBe('Vencido');
  });
});
