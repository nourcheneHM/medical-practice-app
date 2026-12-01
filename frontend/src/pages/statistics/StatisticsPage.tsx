import { useAuth } from "../../contexts/AuthContext";
import { AdminStatistics } from "./AdminStatistics";
import { DoctorStatistics, SecretaryStatistics } from "./ClinicStatistics";
import { PatientStatistics } from "./PatientStatistics";

/**
 * « Statistiques » (OBS-25), loaded on demand with Recharts. The signed-in role picks the page to show; it is not an
 * authorisation: each page calls its own endpoint, which the backend restricts to that role and scopes to the token.
 */
export function StaffStatisticsPage() {
  const { user } = useAuth();
  if (user?.role === "ADMIN") return <AdminStatistics />;
  if (user?.role === "DOCTOR") return <DoctorStatistics />;
  if (user?.role === "SECRETARY") return <SecretaryStatistics />;
  return null;
}

export function PatientStatisticsPage() {
  return <PatientStatistics />;
}
