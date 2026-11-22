import { Navigate, Route, Routes } from "react-router-dom";
import { PortalLayout } from "../layouts/PortalLayout";
import { AppLayout } from "../layouts/AppLayout";
import { GuestOnly, RequireRole } from "./guards";
import { Home } from "../pages/public/Home";
import { Login } from "../pages/public/Login";
import { Register } from "../pages/public/Register";
import { ForgotPassword, NotFound, ResetPassword, VerifyEmail } from "../pages/public/AccountPages";
import { PatientHome } from "../pages/patient/PatientHome";
import { BookAppointment } from "../pages/patient/BookAppointment";
import { MyAppointments } from "../pages/patient/MyAppointments";
import { CheckoutDemo, MyInvoices } from "../pages/patient/MyInvoices";
import { MyHealth } from "../pages/patient/MyHealth";
import { PrivacyConsent, Profile } from "../pages/patient/PrivacyAndProfile";
import { Dashboard } from "../pages/staff/Dashboard";
import { Agenda } from "../pages/staff/Agenda";
import { Patients } from "../pages/staff/Patients";
import { PatientDetail } from "../pages/staff/PatientDetail";
import { Invoices } from "../pages/staff/Invoices";
import { Notifications } from "../pages/staff/Notifications";
import { Availability } from "../pages/staff/Availability";
import { Analytics, AssistantPage } from "../pages/staff/Analytics";
import { AuditLog, PrivacyRequests, SettingsPage, Users } from "../pages/admin/AdminPages";

/** One place for every URL of the application. */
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
        <Route path="patient" element={<RequireRole roles={["PATIENT"]}><PatientHome /></RequireRole>} />
        <Route path="patient/book" element={<RequireRole roles={["PATIENT"]}><BookAppointment /></RequireRole>} />
        <Route path="patient/appointments" element={<RequireRole roles={["PATIENT"]}><MyAppointments /></RequireRole>} />
        <Route path="patient/invoices" element={<RequireRole roles={["PATIENT"]}><MyInvoices /></RequireRole>} />
        <Route path="patient/invoices/:id/checkout-demo" element={<RequireRole roles={["PATIENT"]}><CheckoutDemo /></RequireRole>} />
        <Route path="patient/health" element={<RequireRole roles={["PATIENT"]}><MyHealth /></RequireRole>} />
        <Route path="patient/documents" element={<Navigate to="/patient/health#documents" replace />} />
        <Route path="patient/privacy" element={<RequireRole roles={["PATIENT"]}><PrivacyConsent /></RequireRole>} />
        <Route path="patient/profile" element={<RequireRole roles={["PATIENT"]}><Profile /></RequireRole>} />
        <Route path="*" element={<NotFound />} />
      </Route>
      <Route path="app" element={<RequireRole roles={["DOCTOR", "SECRETARY", "ADMIN"]}><AppLayout /></RequireRole>}>
        <Route index element={<Dashboard />} />
        <Route path="agenda" element={<Agenda />} />
        <Route path="patients" element={<RequireRole roles={["DOCTOR", "SECRETARY"]}><Patients /></RequireRole>} />
        <Route path="patients/:id" element={<RequireRole roles={["DOCTOR", "SECRETARY"]}><PatientDetail /></RequireRole>} />
        <Route path="invoices" element={<Invoices />} />
        <Route path="notifications" element={<RequireRole roles={["SECRETARY", "ADMIN"]}><Notifications /></RequireRole>} />
        <Route path="availability" element={<RequireRole roles={["DOCTOR"]}><Availability /></RequireRole>} />
        <Route path="analytics" element={<RequireRole roles={["DOCTOR", "ADMIN"]}><Analytics /></RequireRole>} />
        <Route path="assistant" element={<RequireRole roles={["DOCTOR", "ADMIN"]}><AssistantPage /></RequireRole>} />
        <Route path="users" element={<RequireRole roles={["ADMIN"]}><Users /></RequireRole>} />
        <Route path="audit" element={<RequireRole roles={["ADMIN"]}><AuditLog /></RequireRole>} />
        <Route path="requests" element={<RequireRole roles={["SECRETARY", "ADMIN"]}><PrivacyRequests /></RequireRole>} />
        <Route path="settings" element={<RequireRole roles={["ADMIN"]}><SettingsPage /></RequireRole>} />
        <Route path="*" element={<Navigate to="/app" replace />} />
      </Route>
    </Routes>
  );
}
