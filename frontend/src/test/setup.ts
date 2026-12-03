import '@testing-library/jest-dom/vitest';
import { afterEach } from 'vitest';
import { cleanup } from '@testing-library/react';

// Vitest runs here without `globals: true` (tests import describe/it/expect explicitly),
// so Testing Library's own automatic cleanup - which only registers itself when it detects
// a global `afterEach` - never kicks in. Without this, DOM nodes rendered by one test stay
// mounted for the next test in the same file and queries start matching duplicates.
afterEach(() => cleanup());
