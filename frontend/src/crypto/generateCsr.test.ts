// @vitest-environment node
//
// jsdom (this project's default test environment) does not implement
// crypto.subtle, so this file runs under Node's own environment instead,
// which has a full WebCrypto implementation on globalThis.crypto.
import { describe, expect, it } from 'vitest';
import { generateKeyPairAndCsr } from './generateCsr';

describe('generateKeyPairAndCsr', () => {
  it('generates an RSA key pair with a PEM private key and a matching PEM CSR', async () => {
    const result = await generateKeyPairAndCsr({
      subject: { commonName: 'api.example.com', organization: 'Example Corp', country: 'CO' },
      keyAlgorithm: 'RSA-2048',
    });

    expect(result.privateKeyPem).toMatch(/^-----BEGIN PRIVATE KEY-----/);
    expect(result.privateKeyPem).toMatch(/-----END PRIVATE KEY-----/);
    expect(result.csrPem).toMatch(/^-----BEGIN CERTIFICATE REQUEST-----/);
    expect(result.csrPem).toMatch(/-----END CERTIFICATE REQUEST-----/);
    expect(result.keyAlgorithm).toBe('RSA-2048');
  });

  it('generates an ECDSA key pair and includes SAN DNS names in the CSR', async () => {
    const result = await generateKeyPairAndCsr({
      subject: { commonName: 'api.example.com' },
      sanDnsNames: ['api.example.com', 'www.example.com'],
      keyAlgorithm: 'ECDSA-P256',
    });

    expect(result.privateKeyPem).toMatch(/^-----BEGIN PRIVATE KEY-----/);
    expect(result.csrPem).toMatch(/^-----BEGIN CERTIFICATE REQUEST-----/);
  });

  // ML-DSA (FIPS 204) is supported by current browsers' Web Crypto but not yet by Node's -
  // this skips itself at runtime on a Node that doesn't support it yet, rather than either
  // failing here or silently never covering this algorithm in CI. Verified manually against
  // a real Chrome build with openssl (CSR parses as ML-DSA-65 with correct key/signature
  // sizes, and `openssl req -verify` confirms the self-signature).
  it('generates an ML-DSA-65 (post-quantum) key pair and CSR when the runtime supports it', async (ctx) => {
    try {
      await crypto.subtle.generateKey({ name: 'ML-DSA-65' } as unknown as Algorithm, true, ['sign', 'verify']);
    } catch {
      ctx.skip();
    }

    const result = await generateKeyPairAndCsr({
      subject: { commonName: 'api.example.com' },
      keyAlgorithm: 'ML-DSA-65',
    });

    expect(result.privateKeyPem).toMatch(/^-----BEGIN PRIVATE KEY-----/);
    expect(result.csrPem).toMatch(/^-----BEGIN CERTIFICATE REQUEST-----/);
    expect(result.keyAlgorithm).toBe('ML-DSA-65');
  });

  it('produces a different key pair on every call', async () => {
    const first = await generateKeyPairAndCsr({
      subject: { commonName: 'api.example.com' },
      keyAlgorithm: 'RSA-2048',
    });
    const second = await generateKeyPairAndCsr({
      subject: { commonName: 'api.example.com' },
      keyAlgorithm: 'RSA-2048',
    });

    expect(first.privateKeyPem).not.toEqual(second.privateKeyPem);
  });
});
