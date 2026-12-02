import { Hourglass } from "lucide-react";
import { ApiError } from "../services/http";
import { ErrorBox, PracticePhone } from "./ui";
import { t } from "../i18n";

export const isPending = (e: unknown) => e instanceof ApiError && e.code === "PATIENT_PROFILE_PENDING";

/** 409 PATIENT_PROFILE_PENDING: the account waits for the practice to attach it to the patient file (account features still work). */
export function PendingProfile() {
  return (
    <div className="alert info" role="status">
      <Hourglass size={18} />
      <div>
        <b>{t("Votre dossier est en cours de vérification par le cabinet.")}</b>
        <div>{t("Dès qu'il sera rattaché à votre compte, vous pourrez prendre rendez-vous et consulter votre dossier. Pour toute question, contactez le cabinet")}<PracticePhone />.</div>
      </div>
    </div>
  );
}

/** Error of a patient page: the pending-profile message, or the usual error box. */
export function PatientError({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  return isPending(error) ? <PendingProfile /> : <ErrorBox error={error} onRetry={onRetry} />;
}
