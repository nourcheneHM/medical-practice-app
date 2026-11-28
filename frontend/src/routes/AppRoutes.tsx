import { lazy, Suspense } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import { useAuth } from "../contexts/AuthContext";
import { GuestOnly, RequireRole } from "./guards";
import { PortalLayout } from "../layouts/PortalLayout";
import { AppLayout } from "../layouts/AppLayout";
import { Home } from "../pages/public/Home";
import { Login } from "../pages/public/Login";
import { Register } from "../pages/public/Register";
import { ForgotPassword, NotFound, PrivacyNotice, ResetPassword, VerifyEmail } from "../pages/public/AccountPages";
import { Account, ForcedPasswordChange } from "../pages/account/Account";
import { PatientHome } from "../pages/patient/PatientHome";
import { BookAppointment } from "../pages/patient/BookAppointment";
import { MyAppointments } from "../pages/patient/MyAppointments";
import { MyInvoice, MyInvoices } from "../pages/patient/MyInvoices";
import { MyHealth } from "../pages/patient/MyHealth";
import { MyContact } from "../pages/patient/MyContact";
import { Dashboard } from "../pages/staff/Dashboard";
import { Loading } from "../components/ui";

// FullCalendar and its time-zone plugin are loaded only with the agenda.
const Agenda = lazy(() => import("../pages/staff/Agenda").then((m) => ({ default: m.Agenda })));
import { Patients } from "../pages/staff/Patients";
import { PatientDetail } from "../pages/staff/PatientDetail";
import { Availability } from "../pages/staff/Availability";
import { Notifications } from "../pages/staff/Notifications";
import { Invoices } from "../pages/staff/Invoices";
import { Users } from "../pages/admin/Users";
import { Assignments, PatientLinks } from "../pages/admin/PatientAdmin";
import { AuditLog, BillingAdmin, ReportingExport, SettingsPage } from "../pages/admin/AdminPages";
import { AssistantPage } from "../pages/staff/AssistantPage";
import { config } from "../config";
import { t } from "../i18n";

const P = ["PATIENT"] as const;
const CLINIC = ["DOCTOR", "SECRETARY"] as const;

/** The account screen sits in the layout of the role: the patient portal, or the back-office. */
function AccountShell() {
  const { user } = useAuth();
  return user?.role === "PATIENT" ? <PortalLayout /> : <AppLayout />;
}

export function AppRoutes() {
  return (
    <Routes>
      <Route element={<PortalLayout />}>
        <Route index element={<Home />} />
        <Route path="login" element={<GuestOnly><Login /></GuestOnly>} />
        <Route path="register" element={<GuestOnly><Register /></GuestOnly>} />
        <Route path="verify-email" element={<VerifyEmail />} />
        <Route path="forgot-password" element={<ForgotPassword />} />
        <Route path="reset-password" element={<ResetPassword />} />
        <Route path="privacy" element={<PrivacyNotice />} />
        <Route path="account/password" element={<RequireRole><ForcedPasswordChange /></RequireRole>} />
        <Route path="patient" element={<RequireRole roles={[...P]}><PatientHome /></RequireRole>} />
        <Route path="patient/book" element={<RequireRole roles={[...P]}><BookAppointment /></RequireRole>} />
        <Route path="patient/appointments" element={<RequireRole roles={[...P]}><MyAppointments /></RequireRole>} />
        <Route path="patient/health" element={<RequireRole roles={[...P]}><MyHealth /></RequireRole>} />
        <Route path="patient/invoices" element={<RequireRole roles={[...P]}><MyInvoices /></RequireRole>} />
        <Route path="patient/invoices/:id" element={<RequireRole roles={[...P]}><MyInvoice /></RequireRole>} />
        <Route path="patient/profile" element={<RequireRole roles={[...P]}><MyContact /></RequireRole>} />
        <Route path="*" element={<NotFound />} />
      </Route>

      <Route path="account" element={<RequireRole><AccountShell /></RequireRole>}>
        <Route index element={<Account />} />
      </Route>

      <Route path="app" element={<RequireRole roles={["DOCTOR", "SECRETARY", "ADMIN"]}><AppLayout /></RequireRole>}>
        <Route index element={<Dashboard />} />
        <Route path="agenda" element={<RequireRole roles={[...CLINIC]}><Suspense fallback={<Loading label={t("Chargement de l'agenda…")} />}><Agenda /></Suspense></RequireRole>} />
        <Route path="patients" element={<RequireRole roles={[...CLINIC]}><Patients /></RequireRole>} />
        <Route path="patients/:id" element={<RequireRole roles={[...CLINIC]}><PatientDetail /></RequireRole>} />
        <Route path="availability" element={<RequireRole roles={[...CLINIC]}><Availability /></RequireRole>} />
        <Route path="notifications" element={<RequireRole roles={["SECRETARY"]}><Notifications /></RequireRole>} />
        <Route path="invoices" element={<RequireRole roles={["SECRETARY"]}><Invoices /></RequireRole>} />
        <Route path="users" element={<RequireRole roles={["ADMIN"]}><Users /></RequireRole>} />
        <Route path="assignments" element={<RequireRole roles={["ADMIN"]}><Assignments /></RequireRole>} />
        <Route path="patient-links" element={<RequireRole roles={["ADMIN"]}><PatientLinks /></RequireRole>} />
        <Route path="audit" element={<RequireRole roles={["ADMIN"]}><AuditLog /></RequireRole>} />
        <Route path="settings" element={<RequireRole roles={["ADMIN"]}><SettingsPage /></RequireRole>} />
        <Route path="billing" element={<RequireRole roles={["ADMIN"]}><BillingAdmin /></RequireRole>} />
        <Route path="reporting" element={<RequireRole roles={["ADMIN"]}><ReportingExport /></RequireRole>} />
        {config.assistantEnabled && <Route path="assistant" element={<RequireRole roles={["DOCTOR", "ADMIN"]}><AssistantPage /></RequireRole>} />}
        <Route path="*" element={<Navigate to="/app" replace />} />
      </Route>
    </Routes>
  );
}
