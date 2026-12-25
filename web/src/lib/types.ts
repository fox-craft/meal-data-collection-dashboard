export type Me = {
  username: string; name: string; email?: string; roles: string[]; permissions: string[];
  entityId?: number | null; entityName?: string | null; rootEntity: boolean; superAdmin: boolean; aggregateOnly: boolean;
  unitLabel: string; unit?: string | null; unitName?: string | null;
};
export type Unit = { code: string; name: string };
export type EntityRef = { id: number; name: string };

export type SurveySummary = {
  uid: string; name: string; formId?: string; restricted: boolean; deploymentActive: boolean; target?: number | null;
  lastSubmissionAt?: string | null; lastSyncedAt?: string | null; responses: number; noConsent: number; consentAsked: boolean;
  last30Days: number; thisMonth: number; unitsReporting: number; entityId: number; entityName: string; aggregateOnly: boolean;
};

export type SyncRun = {
  id: number; trigger: string; status: string; startedAt: string; finishedAt?: string | null; issues: number;
  surveysSynced: number; submissionsFetched: number; message?: string | null; startedBy?: string | null;
};

export type SyncIssue = {
  id: number; severity: 'WARNING' | 'ERROR' | 'CRITICAL'; code: string; message: string; details: Record<string, unknown>;
  status: string; occurrences: number; firstSeen: string; lastSeen: string; resolvedBy?: string | null;
  surveyName?: string | null; surveyUid?: string | null; sourceName?: string | null; entityName: string;
};

export type Overview = {
  kpis: {
    surveys: number; activeSurveys: number; responses: number; noConsent: number; consentSurveys: number;
    responsesThisMonth: number; responsesLast30Days: number; unitsReporting: number; unitsTotal?: number | null;
    lastSubmissionAt?: string | null; lastSyncAt?: string | null;
  };
  surveys: SurveySummary[];
  monthly: { period: string; survey: string; count: number }[];
  yearly: { year: number; count: number }[];
  byUnit: { code: string; name: string; count: number }[];
  lastSync?: SyncRun | null;
};

export type NumericMetric = {
  key: string; label: string; kind: 'SUM' | 'AVG' | 'AVG_POSITIVE' | 'PCT_YES'; unit?: string | null;
  value: number | null; n: number; monthly: { period: string; value: number; n: number }[];
};
export type CategoryMetric = { key: string; label: string; multiple: boolean; items: { category: string; label: string; count: number }[] };

export type SurveyDashboard = {
  survey: {
    uid: string; name: string; formId?: string; restricted: boolean; target?: number | null; deploymentActive: boolean;
    lastSubmissionAt?: string | null; lastSyncedAt?: string | null; entityName: string; consentAsked: boolean;
    aggregateOnly: boolean; canViewSubmissions: boolean; canViewPersonal: boolean;
  };
  kpis: { responses: number; noConsent: number; thisMonth: number; last30Days: number; unitsReporting: number; lastSubmissionAt?: string | null; targetProgress?: number | null };
  responsesMonthly: { period: string; count: number }[];
  responsesDaily: { day: string; count: number }[];
  byUnit: { code: string; name: string; count: number }[];
  metrics: NumericMetric[];
  categories: CategoryMetric[];
};

export type SubmissionPage = {
  total: number; page: number; size: number; masked: boolean;
  items: { id: number; ref: string; submittedAt: string; eventDate: string; submittedBy?: string; unit?: string; unitName?: string;
           ward?: string; hasLocation: boolean; validationStatus?: string; consent?: 'YES' | 'NO' | 'MISSING' | null; missingAtSource: boolean }[];
};

export type Answer = { name: string; label: string; value?: string; masked?: boolean; repeat?: Answer[][] };
export type SubmissionDetail = {
  ref: string; submittedAt: string; eventDate: string; submittedBy?: string; unit?: string; unitName?: string; consent?: string | null;
  validationStatus?: string; missingAtSource: boolean; personalVisible: boolean;
  location?: { latitude: number; longitude: number; generalised: boolean }; answers: Answer[];
};

export type PointFeature = {
  type: 'Feature';
  geometry: { type: 'Point'; coordinates: [number, number] };
  properties: { id: number; survey: string; surveyName: string; date: string; unit?: string; label?: string; value?: string; masked: boolean; maskedReason?: string };
};
export type PointCollection = { type: 'FeatureCollection'; features: PointFeature[]; truncated: boolean; aggregateOnlySurveys: number };
