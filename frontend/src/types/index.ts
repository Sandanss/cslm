export interface Page<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}

export interface ApplicationSummary {
  id: number;
  name: string;
  code: string;
  locationTypeId: number | null;
  locationTypeName: string | null;
  isPrimary: boolean;
}

export interface ApplicationLink {
  applicationId: number;
  locationTypeId?: number | null;
  isPrimary?: boolean;
}

export type SemaphoreStatus = 'GREEN' | 'YELLOW' | 'ORANGE' | 'RED' | 'EXPIRED';

export type RenewalStatus = 'REQUESTED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';

export interface AssetRenewal {
  id: number;
  assetType: string;
  assetId: number;
  assetName: string | null;
  status: RenewalStatus;
  requestedBy: string;
  requestedAt: string;
  updatedBy: string | null;
  updatedAt: string | null;
  newAssetId: number | null;
  newAssetName: string | null;
  // The CSR (PKCS#10) generated in the browser for this renewal - public information only,
  // so it's safe to keep here and re-download as many times as needed.
  csrPem: string | null;
  csrGeneratedAt: string | null;
  notes: string | null;
}

// Another certificate in the same chain of trust (issuer or issued), with its own semaphore so
// an about-to-expire intermediate is visible even when the certificate being viewed is healthy.
export interface CertificateChainSummary {
  id: number;
  name: string;
  expirationDate: string | null;
  daysRemaining: number;
  semaphoreStatus: SemaphoreStatus;
}

export interface CertificateParseResult {
  commonName: string | null;
  subject: string | null;
  issuer: string | null;
  serialNumber: string | null;
  algorithm: string | null;
  keySize: number | null;
  issueDate: string | null;
  expirationDate: string | null;
  suggestedName: string | null;
  certificatePem: string | null;
}

export interface BulkImportError {
  sheet: string;
  rowNumber: number;
  message: string;
}

export interface BulkImportResult {
  success: boolean;
  certificatesCreated: number;
  applicationLinksCreated: number;
  errors: BulkImportError[];
}

export interface Certificate {
  id: number;
  name: string;
  alias: string | null;
  certificateTypeId: number | null;
  certificateTypeName: string | null;
  commonName: string | null;
  subject: string | null;
  issuer: string | null;
  serialNumber: string | null;
  algorithm: string | null;
  keySize: number | null;
  issueDate: string | null;
  expirationDate: string;
  daysRemaining: number;
  semaphoreStatus: SemaphoreStatus;
  environmentId: number;
  environmentName: string;
  teamId: number | null;
  teamName: string | null;
  notes: string | null;
  status: string;
  lastChangeReference: string | null;
  certificateFilePresent: boolean;
  applications: ApplicationSummary[];
  issuerCertificate: CertificateChainSummary | null;
  issuedCertificates: CertificateChainSummary[];
  createdAt: string;
  updatedAt: string;
}

export interface Secret {
  id: number;
  name: string;
  secretTypeId: number | null;
  secretTypeName: string | null;
  description: string | null;
  storageSystem: string | null;
  secretReference: string | null;
  environmentId: number;
  environmentName: string;
  teamId: number | null;
  teamName: string | null;
  expirationDate: string | null;
  daysRemaining: number;
  semaphoreStatus: SemaphoreStatus;
  status: string;
  notes: string | null;
  applications: ApplicationSummary[];
  createdAt: string;
  updatedAt: string;
}

export interface Application {
  id: number;
  name: string;
  code: string;
  description: string | null;
  area: string | null;
  teamId: number | null;
  teamName: string | null;
  owner: string | null;
  ownerEmail: string | null;
  criticality: string;
  status: string;
  createdAt: string;
  updatedAt: string;
}

export interface ApplicationAssetsResponse {
  applicationId: number;
  applicationName: string;
  environments: {
    environmentId: number;
    environmentName: string;
    certificates: Certificate[];
    secrets: Secret[];
  }[];
}

export interface Environment {
  id: number;
  name: string;
  code: string;
  description: string | null;
  production: boolean;
  sortOrder: number;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface Team {
  id: number;
  name: string;
  description: string | null;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface TeamMember {
  id: number;
  username: string;
  email: string;
  fullName: string | null;
  active: boolean;
  roles: string[];
}

export interface AssetType {
  id: number;
  category: 'CERTIFICATE' | 'SECRET';
  code: string;
  name: string;
  description: string | null;
  active: boolean;
}

export interface LocationType {
  id: number;
  code: string;
  name: string;
  description: string | null;
  active: boolean;
}

export interface NotificationRule {
  id: number;
  name: string;
  assetCategory: 'CERTIFICATE' | 'SECRET' | 'ALL';
  daysBefore: number;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface NotificationHistoryItem {
  id: number;
  assetType: 'CERTIFICATE' | 'SECRET';
  assetId: number;
  assetName: string;
  ruleId: number | null;
  ruleName: string | null;
  recipient: string;
  subject: string;
  status: 'SENT' | 'FAILED';
  errorMessage: string | null;
  sentAt: string;
}

export interface AuditLogEntry {
  id: number;
  username: string;
  action: string;
  entityName: string;
  entityId: string | null;
  fieldName: string | null;
  oldValue: string | null;
  newValue: string | null;
  timestamp: string;
}

export interface DashboardSummary {
  totalCertificates: number;
  totalSecrets: number;
  totalApplications: number;
  totalEnvironments: number;
  certificatesExpiringSoon: number;
  secretsExpiringSoon: number;
  certificatesExpired: number;
  secretsExpired: number;
  semaphoreCounts: Record<SemaphoreStatus, number>;
}

export interface ExpiringAsset {
  assetType: 'CERTIFICATE' | 'SECRET';
  assetId: number;
  name: string;
  applicationNames: string;
  environmentName: string;
  teamName: string | null;
  expirationDate: string;
  daysRemaining: number;
  semaphoreStatus: SemaphoreStatus;
}

export interface GraphNode {
  id: string;
  label: string;
  type: string;
  data: Record<string, unknown>;
}

export interface GraphEdge {
  id: string;
  source: string;
  target: string;
  label: string;
}

export interface GraphResponse {
  nodes: GraphNode[];
  edges: GraphEdge[];
}

export interface User {
  id: number;
  username: string;
  email: string;
  fullName: string | null;
  active: boolean;
  roles: string[];
  team: Team | null;
  createdAt: string;
  updatedAt: string;
}

export interface SystemSetting {
  id: number;
  key: string;
  value: string;
  description: string | null;
}

// ---- Network discovery (PoC) ----
export type ScanMode = 'AUTOMATICO' | 'REVISION';
export type ScanRunStatus = 'EN_CURSO' | 'COMPLETADO' | 'FALLIDO';
export type DiscoveryStatus = 'PENDIENTE' | 'REGISTRADO' | 'CONOCIDO' | 'IGNORADO';

export interface ScanRun {
  id: number;
  targetId: number;
  targetName: string;
  status: ScanRunStatus;
  triggeredBy: string | null;
  startedAt: string;
  finishedAt: string | null;
  endpointsTotal: number;
  endpointsScanned: number;
  endpointsTls: number;
  foundRegistered: number;
  foundPending: number;
  foundKnown: number;
  foundIgnored: number;
  errorsCount: number;
  errorSummary: string | null;
}

export interface ScanTarget {
  id: number;
  name: string;
  hosts: string;
  ports: string;
  mode: ScanMode;
  environmentId: number | null;
  environmentName: string | null;
  teamId: number | null;
  teamName: string | null;
  applicationId: number | null;
  applicationName: string | null;
  locationTypeId: number | null;
  locationTypeName: string | null;
  enabled: boolean;
  endpointCount: number;
  createdBy: string | null;
  createdAt: string;
  updatedAt: string;
  lastRun: ScanRun | null;
}

export interface DiscoveredCertificate {
  id: number;
  targetId: number;
  targetName: string;
  status: DiscoveryStatus;
  commonName: string | null;
  subject: string | null;
  issuer: string | null;
  serialNumber: string | null;
  subjectAltNames: string | null;
  notBefore: string | null;
  notAfter: string;
  daysRemaining: number;
  semaphoreStatus: SemaphoreStatus;
  algorithm: string | null;
  keySize: number | null;
  endpoints: string[];
  certificateId: number | null;
  firstSeenAt: string;
  lastSeenAt: string;
  decidedBy: string | null;
  decidedAt: string | null;
  ignoreReason: string | null;
}

export interface BulkDecisionResult {
  processed: number;
  registered: number;
  known: number;
  ignored: number;
  errors: string[];
}
