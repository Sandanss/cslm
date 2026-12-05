import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import RenewalSection from './RenewalSection';
import type { AssetRenewal, Certificate } from '../types';

const listCertificateRenewalsMock = vi.hoisted(() => vi.fn());
const requestCertificateRenewalMock = vi.hoisted(() => vi.fn());
const updateRenewalStatusMock = vi.hoisted(() => vi.fn());
const attachRenewalCsrMock = vi.hoisted(() => vi.fn());
const completeRenewalWithCertificateMock = vi.hoisted(() => vi.fn());
vi.mock('../api/endpoints', () => ({
  listCertificateRenewals: listCertificateRenewalsMock,
  requestCertificateRenewal: requestCertificateRenewalMock,
  updateRenewalStatus: updateRenewalStatusMock,
  attachRenewalCsr: attachRenewalCsrMock,
  completeRenewalWithCertificate: completeRenewalWithCertificateMock,
}));

const generateKeyPairAndCsrMock = vi.hoisted(() => vi.fn());
const downloadTextFileMock = vi.hoisted(() => vi.fn());
vi.mock('../crypto/generateCsr', () => ({
  generateKeyPairAndCsr: generateKeyPairAndCsrMock,
  downloadTextFile: downloadTextFileMock,
}));

const certificate: Certificate = {
  id: 10,
  name: 'api-prod',
  alias: null,
  certificateTypeId: null,
  certificateTypeName: null,
  commonName: 'api.example.com',
  subject: null,
  issuer: null,
  serialNumber: null,
  algorithm: null,
  keySize: null,
  issueDate: null,
  expirationDate: '2027-01-01',
  daysRemaining: 30,
  semaphoreStatus: 'YELLOW',
  environmentId: 1,
  environmentName: 'Production',
  teamId: null,
  teamName: null,
  notes: null,
  status: 'ACTIVE',
  lastChangeReference: null,
  certificateFilePresent: false,
  applications: [],
  issuerCertificate: null,
  issuedCertificates: [],
  createdAt: '2026-01-01T00:00:00',
  updatedAt: '2026-01-01T00:00:00',
};

function renewal(overrides: Partial<AssetRenewal>): AssetRenewal {
  return {
    id: 1,
    assetType: 'CERTIFICATE',
    assetId: 10,
    assetName: 'api-prod',
    status: 'REQUESTED',
    requestedBy: 'jsmith',
    requestedAt: '2026-01-01T00:00:00',
    updatedBy: null,
    updatedAt: null,
    newAssetId: null,
    newAssetName: null,
    csrPem: null,
    csrGeneratedAt: null,
    notes: null,
    ...overrides,
  };
}

function renderSection() {
  return render(
    <MemoryRouter>
      <RenewalSection certificate={certificate} canWrite onChanged={vi.fn()} />
    </MemoryRouter>
  );
}

describe('RenewalSection', () => {
  beforeEach(() => {
    listCertificateRenewalsMock.mockReset();
    requestCertificateRenewalMock.mockReset();
    updateRenewalStatusMock.mockReset();
    attachRenewalCsrMock.mockReset();
    completeRenewalWithCertificateMock.mockReset();
    generateKeyPairAndCsrMock.mockReset();
    downloadTextFileMock.mockReset();
  });

  it('shows a message when there are no renewals yet', async () => {
    listCertificateRenewalsMock.mockResolvedValue([]);
    renderSection();

    expect(await screen.findByText(/sin renovaciones registradas/i)).toBeInTheDocument();
  });

  it('offers "Generar llaves y CSR" for an open renewal without a CSR yet', async () => {
    listCertificateRenewalsMock.mockResolvedValue([renewal({})]);
    renderSection();

    expect(await screen.findByRole('button', { name: /generar llaves y csr/i })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /descargar csr/i })).not.toBeInTheDocument();
  });

  it('generates a CSR, requires downloading the private key first, then attaches the CSR to the renewal', async () => {
    listCertificateRenewalsMock
      .mockResolvedValueOnce([renewal({})])
      .mockResolvedValueOnce([renewal({ status: 'IN_PROGRESS', csrPem: 'CSR-PEM', csrGeneratedAt: '2026-01-02T00:00:00' })]);
    generateKeyPairAndCsrMock.mockResolvedValue({
      privateKeyPem: 'PRIVATE-KEY-PEM',
      csrPem: 'CSR-PEM',
      keyAlgorithm: 'RSA-2048',
    });
    attachRenewalCsrMock.mockResolvedValue(undefined);

    renderSection();
    await userEvent.click(await screen.findByRole('button', { name: /generar llaves y csr/i }));

    // The CN field is prefilled from the certificate, so the dialog's own generate button is enabled right away.
    const dialogGenerateButton = screen.getByRole('button', { name: /^generar llaves y csr$/i });
    await userEvent.click(dialogGenerateButton);

    const downloadButton = await screen.findByRole('button', { name: /descargar llave privada/i });
    const saveButton = screen.getByRole('button', { name: /guardar csr y continuar/i });
    expect(saveButton).toBeDisabled();

    await userEvent.click(downloadButton);
    expect(downloadTextFileMock).toHaveBeenCalledWith(expect.stringContaining('private-key.pem'), 'PRIVATE-KEY-PEM');
    expect(saveButton).toBeEnabled();

    await userEvent.click(saveButton);

    await waitFor(() => expect(attachRenewalCsrMock).toHaveBeenCalledWith(1, 'CSR-PEM'));
    expect(await screen.findByRole('button', { name: /descargar csr/i })).toBeInTheDocument();
  });

  it('downloads the stored CSR directly without regenerating it', async () => {
    listCertificateRenewalsMock.mockResolvedValue([
      renewal({ status: 'IN_PROGRESS', csrPem: 'STORED-CSR-PEM', csrGeneratedAt: '2026-01-02T00:00:00' }),
    ]);
    renderSection();

    await userEvent.click(await screen.findByRole('button', { name: /descargar csr/i }));

    expect(downloadTextFileMock).toHaveBeenCalledWith('api-prod.csr', 'STORED-CSR-PEM');
    expect(generateKeyPairAndCsrMock).not.toHaveBeenCalled();
  });

  it('uploads a signed certificate to complete the renewal', async () => {
    listCertificateRenewalsMock
      .mockResolvedValueOnce([renewal({ status: 'IN_PROGRESS', csrPem: 'STORED-CSR-PEM' })])
      .mockResolvedValueOnce([
        renewal({ status: 'COMPLETED', csrPem: 'STORED-CSR-PEM', newAssetId: 20, newAssetName: 'api-prod-new' }),
      ]);
    completeRenewalWithCertificateMock.mockResolvedValue(undefined);

    renderSection();
    await userEvent.click(await screen.findByRole('button', { name: /subir certificado firmado/i }));

    const file = new File(['cert-bytes'], 'signed.crt', { type: 'application/x-x509-ca-cert' });
    const input = screen.getByTestId('signed-certificate-file-input');
    await userEvent.upload(input, file);

    await userEvent.click(screen.getByRole('button', { name: /subir y completar renovación/i }));

    await waitFor(() => expect(completeRenewalWithCertificateMock).toHaveBeenCalledWith(1, file));
    expect(await screen.findByText('api-prod-new')).toBeInTheDocument();
  });

  it('shows an error when attaching the CSR fails', async () => {
    listCertificateRenewalsMock.mockResolvedValue([renewal({})]);
    generateKeyPairAndCsrMock.mockResolvedValue({
      privateKeyPem: 'PRIVATE-KEY-PEM',
      csrPem: 'CSR-PEM',
      keyAlgorithm: 'RSA-2048',
    });
    attachRenewalCsrMock.mockRejectedValue(new Error('boom'));

    renderSection();
    await userEvent.click(await screen.findByRole('button', { name: /generar llaves y csr/i }));
    await userEvent.click(screen.getByRole('button', { name: /^generar llaves y csr$/i }));
    await userEvent.click(await screen.findByRole('button', { name: /descargar llave privada/i }));
    await userEvent.click(screen.getByRole('button', { name: /guardar csr y continuar/i }));

    expect(await screen.findByText(/boom/i)).toBeInTheDocument();
  });
});
