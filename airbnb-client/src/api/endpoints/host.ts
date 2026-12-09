import apiClient from "../client";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;

export interface ApiResponse<T> {
  success: boolean;
  message: string;
  data: T;
}

export interface HostIncomeTransaction {
  id: string;
  type: string;
  bookingId: string;
  status: string;
  amount: number;
  currency: string;
  payoutMethod?: string | null;
  description?: string | null;
  providerId?: string | null;
  failureReason?: string | null;
  scheduledAt?: string | null;
  processedAt?: string | null;
  createdAt?: string | null;
}

export interface HostPayoutAccount {
  id: string;
  hostId: string;
  bankCode: string;
  bankName: string;
  accountNumberMasked: string;
  accountHolderName: string;
  isDefault: boolean;
  status: string;
}

const authConfig = (token: string | null) => ({
  headers: token ? { Authorization: `Bearer ${token}` } : undefined,
});

export async function listHostIncomeTransactions(
  token: string | null,
  hostId: string,
): Promise<HostIncomeTransaction[]> {
  const res = await apiClient.get(
    `${prefix}/payments/transactions/host/${encodeURIComponent(hostId)}/income`,
    authConfig(token),
  );

  return Array.isArray(res.data) ? res.data : (res.data?.data ?? []);
}

export async function createHostPayoutAccount(
  token: string | null,
  data: {
    bankCode: string;
    bankName: string;
    accountNumber: string;
    accountHolderName: string;
    isDefault: boolean;
  },
): Promise<ApiResponse<HostPayoutAccount>> {
  const res = await apiClient.post(
    `${prefix}/users/host-payout-accounts`,
    data,
    authConfig(token),
  );
  return res.data;
}

export async function listMyHostPayoutAccounts(
  token: string | null,
): Promise<HostPayoutAccount[]> {
  const res = await apiClient.get(
    `${prefix}/users/host-payout-accounts/me`,
    authConfig(token),
  );
  return Array.isArray(res.data) ? res.data : (res.data?.data ?? []);
}

export async function setDefaultHostPayoutAccount(
  token: string | null,
  accountId: string,
): Promise<ApiResponse<HostPayoutAccount>> {
  const res = await apiClient.put(
    `${prefix}/users/host-payout-accounts/${encodeURIComponent(accountId)}/default`,
    {},
    authConfig(token),
  );
  return res.data;
}

export async function deactivateHostPayoutAccount(
  token: string | null,
  accountId: string,
): Promise<ApiResponse<HostPayoutAccount>> {
  const res = await apiClient.delete(
    `${prefix}/users/host-payout-accounts/${encodeURIComponent(accountId)}`,
    authConfig(token),
  );
  return res.data;
}
