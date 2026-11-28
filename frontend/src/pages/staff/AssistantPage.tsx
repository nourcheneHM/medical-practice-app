import { useDocumentTitle } from "../../hooks/useAsync";
import { PageHeader } from "../../components/ui";
import { AnalyticsAssistant } from "../../components/ai/AnalyticsAssistant";
import { t } from "../../i18n";

/** Full-page statistics assistant (DOCTOR: own figures; ADMIN: the practice). Shown only when the assistant is enabled. */
export function AssistantPage() {
  useDocumentTitle(t("Assistant statistiques"));
  return (
    <div>
      <PageHeader title={t("Assistant statistiques")} sub={t("Posez vos questions en langage courant. L'assistant choisit une statistique prédéfinie et une période ; les chiffres viennent directement des vues agrégées du cabinet.")} />
      <AnalyticsAssistant />
    </div>
  );
}
