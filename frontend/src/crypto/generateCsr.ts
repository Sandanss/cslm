import 'reflect-metadata';
import {
  DNS,
  Pkcs10CertificateRequestGenerator,
  PemConverter,
  SubjectAlternativeNameExtension,
  type JsonGeneralNames,
} from '@peculiar/x509';

// This module never sends the generated key pair anywhere: both PEM strings it returns
// (privateKeyPem, csrPem) live only in the caller's memory, for a one-time local download.
// CSLM's backend never sees - and therefore can never persist - the private key.

export type KeyAlgorithmChoice =
  | 'RSA-2048'
  | 'RSA-4096'
  | 'ECDSA-P256'
  | 'ECDSA-P384'
  // NIST FIPS 204 post-quantum signatures. Only supported by browsers that have shipped
  // ML-DSA in Web Crypto - check before offering it to users on an older browser.
  | 'ML-DSA-44'
  | 'ML-DSA-65'
  | 'ML-DSA-87';

export interface CsrSubject {
  commonName: string;
  organization?: string;
  organizationalUnit?: string;
  locality?: string;
  state?: string;
  country?: string;
}

export interface GenerateCsrParams {
  subject: CsrSubject;
  sanDnsNames?: string[];
  keyAlgorithm: KeyAlgorithmChoice;
}

export interface GenerateCsrResult {
  privateKeyPem: string;
  csrPem: string;
  keyAlgorithm: KeyAlgorithmChoice;
}

function buildSubjectDn(subject: CsrSubject): string {
  const parts: string[] = [`CN=${subject.commonName}`];
  if (subject.organization) parts.push(`O=${subject.organization}`);
  if (subject.organizationalUnit) parts.push(`OU=${subject.organizationalUnit}`);
  if (subject.locality) parts.push(`L=${subject.locality}`);
  if (subject.state) parts.push(`ST=${subject.state}`);
  if (subject.country) parts.push(`C=${subject.country}`);
  return parts.join(',');
}

function keyGenerationAlgorithm(choice: KeyAlgorithmChoice): RsaHashedKeyGenParams | EcKeyGenParams | Algorithm {
  switch (choice) {
    case 'RSA-2048':
      return { name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' };
    case 'RSA-4096':
      return { name: 'RSASSA-PKCS1-v1_5', modulusLength: 4096, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' };
    case 'ECDSA-P256':
      return { name: 'ECDSA', namedCurve: 'P-256' };
    case 'ECDSA-P384':
      return { name: 'ECDSA', namedCurve: 'P-384' };
    case 'ML-DSA-44':
    case 'ML-DSA-65':
    case 'ML-DSA-87':
      // FIPS 204 carries no parameters beyond the name (same convention as Ed25519).
      return { name: choice };
  }
}

function signingAlgorithm(choice: KeyAlgorithmChoice): Algorithm | EcdsaParams {
  if (choice.startsWith('ML-DSA')) return { name: choice };
  return choice.startsWith('ECDSA') ? { name: 'ECDSA', hash: 'SHA-256' } : { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' };
}

export async function generateKeyPairAndCsr(params: GenerateCsrParams): Promise<GenerateCsrResult> {
  // RSA, ECDSA and ML-DSA are all asymmetric, so this always yields a key pair - the
  // CryptoKey branch in generateKey's generic overload is for symmetric algorithms only.
  const keys = (await crypto.subtle.generateKey(
    keyGenerationAlgorithm(params.keyAlgorithm),
    true,
    ['sign', 'verify']
  )) as CryptoKeyPair;

  const extensions = [];
  if (params.sanDnsNames && params.sanDnsNames.length > 0) {
    const sanJson: JsonGeneralNames = params.sanDnsNames.map((value) => ({ type: DNS, value }));
    extensions.push(new SubjectAlternativeNameExtension(sanJson, false));
  }

  const csr = await Pkcs10CertificateRequestGenerator.create({
    name: buildSubjectDn(params.subject),
    keys,
    signingAlgorithm: signingAlgorithm(params.keyAlgorithm),
    extensions,
  });

  const pkcs8 = await crypto.subtle.exportKey('pkcs8', keys.privateKey);
  const privateKeyPem = PemConverter.encode(pkcs8, PemConverter.PrivateKeyTag);

  return {
    privateKeyPem,
    csrPem: csr.toString('pem'),
    keyAlgorithm: params.keyAlgorithm,
  };
}

export function downloadTextFile(filename: string, contents: string) {
  const blob = new Blob([contents], { type: 'application/x-pem-file' });
  const url = URL.createObjectURL(blob);
  try {
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
  } finally {
    URL.revokeObjectURL(url);
  }
}
