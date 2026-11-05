import DashboardLayout from "@/layouts/dashboard-layout";
import { HostRouteGuard } from "@/components/auth/host-route-guard";

export default function Layout({ children }: { children: React.ReactNode }) {
  return (
    <DashboardLayout showFooter={false}>
      <HostRouteGuard>{children}</HostRouteGuard>
    </DashboardLayout>
  );
}
