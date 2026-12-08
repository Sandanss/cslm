import { apiClient } from './client';
import type {
  ApplicationAssetsResponse,
  AssetRenewal,
  AuditLogEntry,
  Application,
  AssetType,
  BulkDecisionResult,
  BulkImportResult,
  Certificate,
  DiscoveredCertificate,
  DiscoveryStatus,
  ScanRun,
  ScanTarget,
  CertificateParseResult,
  DashboardSummary,
  Environment,
  ExpiringAsset,
  GraphResponse,
  LocationType,
  NotificationHistoryItem,
  NotificationRule,
  Page,
  RenewalStatus,
  Secret,
  SystemSetting,
  Team,
  TeamMember,
  User,
} from '../types';

// ---- Auth ----
export interface LoginResponse {
  token: string;
  username: string;
  roles: string[];
  expiresAt: string;
}
export const login = (username: string, password: string) =>
  apiClient.post<LoginResponse>('/auth/login', { username, password }).then((r) => r.data);
export const getAuthConfig = () =>
  apiClient.get<{ googleSsoEnabled: boolean }>('/auth/config').then((r) => r.data);

// ---- Dashboard ----
export const getDashboardSummary = (teamId?: number) =>
  apiClient.get<DashboardSummary>('/dashboard/summary', { params: { teamId } }).then((r) => r.data);
export const getExpiringAssets = (withinDays?: number, teamId?: number) =>
  apiClient.get<ExpiringAsset[]>('/dashboard/expiring', { params: { withinDays, teamId } }).then((r) => r.data);
export async function exportExpiringAssetsCsv(withinDays?: number, teamId?: number) {
  const response = await apiClient.get<Blob>('/dashboard/expiring/export', {
    params: { withinDays, teamId },
    responseType: 'blob',
  });
  downloadBlobResponse(response, 'proximos_vencimientos.csv');
}

// ---- Certificates ----
export interface AssetSearchParams {
  environmentId?: number;
  production?: boolean;
  status?: string;
  typeId?: number;
  applicationId?: number;
  teamId?: number;
  search?: string;
  page?: number;
  size?: number;
  sort?: string;
}
export const searchCertificates = (params: AssetSearchParams) =>
  apiClient.get<Page<Certificate>>('/certificates', { params }).then((r) => r.data);
export const getCertificate = (id: number) => apiClient.get<Certificate>(`/certificates/${id}`).then((r) => r.data);
export const createCertificate = (payload: Record<string, unknown>) =>
  apiClient.post<Certificate>('/certificates', payload).then((r) => r.data);
export const updateCertificate = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<Certificate>(`/certificates/${id}`, payload).then((r) => r.data);
export const deleteCertificate = (id: number) => apiClient.delete(`/certificates/${id}`);
export const getCertificateDependencies = (id: number) =>
  apiClient.get<GraphResponse>(`/certificates/${id}/dependencies`).then((r) => r.data);
export const parseCertificateFile = (file: File) => {
  const formData = new FormData();
  formData.append('file', file);
  return apiClient
    .post<CertificateParseResult>('/certificates/parse', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
    })
    .then((r) => r.data);
};
function downloadBlobResponse(response: { data: Blob; headers: Record<string, unknown> }, fallbackFileName: string) {
  const disposition = response.headers['content-disposition'] as string | undefined;
  const match = disposition?.match(/filename="?([^"]+)"?/);
  const fileName = match?.[1] || fallbackFileName;
  const url = window.URL.createObjectURL(response.data);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  window.URL.revokeObjectURL(url);
}

export async function downloadCertificateFile(id: number) {
  const response = await apiClient.get<Blob>(`/certificates/${id}/file`, { responseType: 'blob' });
  downloadBlobResponse(response, `certificate-${id}.crt`);
}

export async function exportCertificatesCsv(params: Omit<AssetSearchParams, 'page' | 'size' | 'sort'>) {
  const response = await apiClient.get<Blob>('/certificates/export', { params, responseType: 'blob' });
  downloadBlobResponse(response, 'certificates.csv');
}

export const importCertificates = (file: File) => {
  const formData = new FormData();
  formData.append('file', file);
  return apiClient
    .post<BulkImportResult>('/certificates/import', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
    })
    .then((r) => r.data);
};

// ---- Certificate renewals ----
export const listCertificateRenewals = (certificateId: number) =>
  apiClient.get<AssetRenewal[]>(`/certificates/${certificateId}/renewals`).then((r) => r.data);
export const requestCertificateRenewal = (certificateId: number, notes?: string) =>
  apiClient.post<AssetRenewal>(`/certificates/${certificateId}/renewals`, { notes }).then((r) => r.data);
export const updateRenewalStatus = (renewalId: number, status: RenewalStatus, notes?: string) =>
  apiClient.put<AssetRenewal>(`/renewals/${renewalId}/status`, { status, notes }).then((r) => r.data);
export const completeRenewal = (renewalId: number, newCertificateId: number) =>
  apiClient.put<AssetRenewal>(`/renewals/${renewalId}/complete`, { newCertificateId }).then((r) => r.data);
export const attachRenewalCsr = (renewalId: number, csrPem: string) =>
  apiClient.put<AssetRenewal>(`/renewals/${renewalId}/csr`, { csrPem }).then((r) => r.data);
export const completeRenewalWithCertificate = (renewalId: number, file: File) => {
  const formData = new FormData();
  formData.append('file', file);
  return apiClient
    .post<AssetRenewal>(`/renewals/${renewalId}/complete-with-certificate`, formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
    })
    .then((r) => r.data);
};

// ---- Secrets ----
export const searchSecrets = (params: AssetSearchParams) =>
  apiClient.get<Page<Secret>>('/secrets', { params }).then((r) => r.data);
export const getSecret = (id: number) => apiClient.get<Secret>(`/secrets/${id}`).then((r) => r.data);
export const createSecret = (payload: Record<string, unknown>) =>
  apiClient.post<Secret>('/secrets', payload).then((r) => r.data);
export const updateSecret = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<Secret>(`/secrets/${id}`, payload).then((r) => r.data);
export const deleteSecret = (id: number) => apiClient.delete(`/secrets/${id}`);
export async function exportSecretsCsv(params: Omit<AssetSearchParams, 'page' | 'size' | 'sort'>) {
  const response = await apiClient.get<Blob>('/secrets/export', { params, responseType: 'blob' });
  downloadBlobResponse(response, 'secrets.csv');
}
export const getSecretDependencies = (id: number) =>
  apiClient.get<GraphResponse>(`/secrets/${id}/dependencies`).then((r) => r.data);

// ---- Applications ----
export const searchApplications = (params: { search?: string; page?: number; size?: number }) =>
  apiClient.get<Page<Application>>('/applications', { params }).then((r) => r.data);
export const getApplication = (id: number) => apiClient.get<Application>(`/applications/${id}`).then((r) => r.data);
export const createApplication = (payload: Record<string, unknown>) =>
  apiClient.post<Application>('/applications', payload).then((r) => r.data);
export const updateApplication = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<Application>(`/applications/${id}`, payload).then((r) => r.data);
export const deleteApplication = (id: number) => apiClient.delete(`/applications/${id}`);
export const getApplicationAssets = (id: number) =>
  apiClient.get<ApplicationAssetsResponse>(`/applications/${id}/assets`).then((r) => r.data);
export const getApplicationGraph = (id: number) =>
  apiClient.get<GraphResponse>(`/applications/${id}/graph`).then((r) => r.data);

// ---- Environments ----
export const listEnvironments = (onlyActive = false) =>
  apiClient.get<Environment[]>('/environments', { params: { onlyActive } }).then((r) => r.data);
export const createEnvironment = (payload: Record<string, unknown>) =>
  apiClient.post<Environment>('/environments', payload).then((r) => r.data);
export const updateEnvironment = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<Environment>(`/environments/${id}`, payload).then((r) => r.data);
export const deleteEnvironment = (id: number) => apiClient.delete(`/environments/${id}`);

// ---- Teams ----
export const listTeams = () => apiClient.get<Team[]>('/teams').then((r) => r.data);
export const createTeam = (payload: Record<string, unknown>) => apiClient.post<Team>('/teams', payload).then((r) => r.data);
export const updateTeam = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<Team>(`/teams/${id}`, payload).then((r) => r.data);
export const deleteTeam = (id: number) => apiClient.delete(`/teams/${id}`);
export const getMyTeamMembers = () => apiClient.get<TeamMember[]>('/teams/my-members').then((r) => r.data);
export const getMyTeam = () => apiClient.get<Team | null>('/teams/my-team').then((r) => r.data);

// ---- Catalogs ----
export const listAssetTypes = (category?: 'CERTIFICATE' | 'SECRET') =>
  apiClient.get<AssetType[]>('/admin/asset-types', { params: { category } }).then((r) => r.data);
export const createAssetType = (payload: Record<string, unknown>) =>
  apiClient.post<AssetType>('/admin/asset-types', payload).then((r) => r.data);
export const updateAssetType = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<AssetType>(`/admin/asset-types/${id}`, payload).then((r) => r.data);
export const deleteAssetType = (id: number) => apiClient.delete(`/admin/asset-types/${id}`);

export const listLocationTypes = () => apiClient.get<LocationType[]>('/admin/location-types').then((r) => r.data);
export const createLocationType = (payload: Record<string, unknown>) =>
  apiClient.post<LocationType>('/admin/location-types', payload).then((r) => r.data);
export const updateLocationType = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<LocationType>(`/admin/location-types/${id}`, payload).then((r) => r.data);
export const deleteLocationType = (id: number) => apiClient.delete(`/admin/location-types/${id}`);

// ---- Application <-> Asset links ----
export const linkAsset = (payload: {
  applicationId: number;
  assetType: string;
  assetId: number;
  locationTypeId?: number | null;
  isPrimary?: boolean;
}) => apiClient.post('/application-assets', payload);
export const unlinkAsset = (applicationId: number, assetType: string, assetId: number) =>
  apiClient.delete('/application-assets', { params: { applicationId, assetType, assetId } });

// ---- Notifications ----
export const listNotificationHistory = (params: { page?: number; size?: number }) =>
  apiClient.get<Page<NotificationHistoryItem>>('/notifications', { params }).then((r) => r.data);
export const sendTestNotification = (assetType: string, assetId: number) =>
  apiClient.post<NotificationHistoryItem>('/notifications/test', { assetType, assetId }).then((r) => r.data);
export const listNotificationRules = () => apiClient.get<NotificationRule[]>('/notifications/rules').then((r) => r.data);
export const createNotificationRule = (payload: Record<string, unknown>) =>
  apiClient.post<NotificationRule>('/notifications/rules', payload).then((r) => r.data);
export const updateNotificationRule = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<NotificationRule>(`/notifications/rules/${id}`, payload).then((r) => r.data);
export const deleteNotificationRule = (id: number) => apiClient.delete(`/notifications/rules/${id}`);

// ---- Audit log ----
export const listAuditLog = (params: { entityName?: string; entityId?: string; page?: number; size?: number }) =>
  apiClient.get<Page<AuditLogEntry>>('/audit-log', { params }).then((r) => r.data);

// ---- Users (admin) ----
export const listUsers = () => apiClient.get<User[]>('/admin/users').then((r) => r.data);
export const createUser = (payload: Record<string, unknown>) => apiClient.post<User>('/admin/users', payload).then((r) => r.data);
export const updateUser = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<User>(`/admin/users/${id}`, payload).then((r) => r.data);
export const deleteUser = (id: number) => apiClient.delete(`/admin/users/${id}`);

// ---- Network discovery (PoC) ----
export const listScanTargets = () => apiClient.get<ScanTarget[]>('/discovery/targets').then((r) => r.data);
export const createScanTarget = (payload: Record<string, unknown>) =>
  apiClient.post<ScanTarget>('/discovery/targets', payload).then((r) => r.data);
export const updateScanTarget = (id: number, payload: Record<string, unknown>) =>
  apiClient.put<ScanTarget>(`/discovery/targets/${id}`, payload).then((r) => r.data);
export const deleteScanTarget = (id: number) => apiClient.delete(`/discovery/targets/${id}`);
export const startScan = (id: number) => apiClient.post<ScanRun>(`/discovery/targets/${id}/scan`).then((r) => r.data);
export const listScanRuns = (params: { targetId?: number; page?: number; size?: number }) =>
  apiClient.get<Page<ScanRun>>('/discovery/runs', { params }).then((r) => r.data);
export const listDiscoveredCertificates = (params: {
  status?: DiscoveryStatus;
  targetId?: number;
  q?: string;
  page?: number;
  size?: number;
}) => apiClient.get<Page<DiscoveredCertificate>>('/discovery/findings', { params }).then((r) => r.data);
export const approveDiscovered = (payload: {
  ids: number[];
  environmentId: number;
  teamId?: number | null;
  applicationId?: number | null;
  locationTypeId?: number | null;
}) => apiClient.post<BulkDecisionResult>('/discovery/findings/approve', payload).then((r) => r.data);
export const ignoreDiscovered = (ids: number[], reason?: string) =>
  apiClient.post<BulkDecisionResult>('/discovery/findings/ignore', { ids, reason }).then((r) => r.data);

// ---- System settings ----
export const listSystemSettings = () => apiClient.get<SystemSetting[]>('/admin/settings').then((r) => r.data);
export const updateSystemSetting = (key: string, value: string) =>
  apiClient.put<SystemSetting>(`/admin/settings/${key}`, { value }).then((r) => r.data);
