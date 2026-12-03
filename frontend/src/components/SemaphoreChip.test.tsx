import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import SemaphoreChip from './SemaphoreChip';

describe('SemaphoreChip', () => {
  it('renders the icon and Spanish label for a status without days', () => {
    render(<SemaphoreChip status="GREEN" />);
    expect(screen.getByText('🟢 OK')).toBeInTheDocument();
  });

  it('appends the remaining days when provided', () => {
    render(<SemaphoreChip status="RED" days={5} />);
    expect(screen.getByText('🔴 Crítico (5d)')).toBeInTheDocument();
  });

  it('shows negative days as-is for an expired asset', () => {
    render(<SemaphoreChip status="EXPIRED" days={-16} />);
    expect(screen.getByText('⚫ Vencido (-16d)')).toBeInTheDocument();
  });

  it('omits the day count when days is explicitly zero but still truthy-checked correctly', () => {
    render(<SemaphoreChip status="ORANGE" days={0} />);
    // days === 0 is neither undefined nor null, so it must still be rendered.
    expect(screen.getByText('🟠 Atención (0d)')).toBeInTheDocument();
  });
});
