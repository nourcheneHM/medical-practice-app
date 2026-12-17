// The part of the demo data that SQL cannot write: fictitious people, and medical texts encrypted like the application
// does it (AES-256-GCM, format v2, bound to the column and the row: FieldEncryptor.java). Run by start.ps1 -Seed:
//   node demo-data.mjs <application-local.yml> <documents folder> <output.sql>
// The output only fills temporary tables; seed-demo.sql (included at its end) turns them into patients, visits and files.
import { createCipheriv, createHash, randomBytes, randomUUID } from "node:crypto";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

// ---------------------------------------------------------------- encryption

/** { id, key } of the active key in the YAML configuration, or an error that never quotes a value. */
export function activeKey(yaml) {
  const value = (name) => new RegExp(`^[ \\t]+${name}:[ \\t]*["']?([^\\s"'#]+)`, "m").exec(yaml)?.[1];
  const id = value("active-key-id");
  const key = Buffer.from((id && value(id)) ?? "", "base64");
  if (key.length !== 32) throw new Error("app.encryption.active-key-id and its 32-byte key were not found in the configuration");
  return { id, key };
}

export function seal({ id, key }, plain, column, rowId) {
  const iv = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", key, iv);
  cipher.setAAD(Buffer.from(`v2|${id}|${column}|${rowId}`));
  return Buffer.concat([iv, cipher.update(plain), cipher.final(), cipher.getAuthTag()]);
}

// ---------------------------------------------------------------- repeatable random choices

let state = 42;
const random = () => {
  state = (state * 1103515245 + 12345) % 2147483648;
  return state / 2147483648;
};
const between = (a, b) => a + Math.floor(random() * (b - a + 1));
const pick = (list) => list[between(0, list.length - 1)];

// ---------------------------------------------------------------- people

const WOMEN = ["Amel", "Asma", "Cyrine", "Dorra", "Emna", "Fatma", "Feriel", "Hajer", "Hela", "Ines", "Khadija", "Lamia", "Maha", "Manel", "Mariem", "Meriem", "Nadia", "Olfa", "Rania", "Rim", "Rym", "Sarra", "Sirine", "Wafa", "Yosra", "Zeineb"];
const MEN = ["Adel", "Ahmed", "Anis", "Aymen", "Bilel", "Chokri", "Fares", "Habib", "Hamdi", "Hatem", "Houssem", "Iheb", "Kais", "Lotfi", "Mahdi", "Mehdi", "Mohamed", "Mourad", "Nizar", "Oussama", "Ridha", "Sami", "Skander", "Sofiane", "Walid", "Youssef"];
const LAST = ["Abidi", "Ayari", "Baccouche", "Belhadj", "Ben Ali", "Ben Amor", "Ben Romdhane", "Ben Salah", "Bouazizi", "Bouzid", "Chaabane", "Chebbi", "Cherif", "Dridi", "Ferchichi", "Gharbi", "Hammami", "Jaziri", "Jebali", "Jlassi", "Karoui", "Khelifi", "Ksouri", "Laabidi", "Maaloul", "Mabrouk", "Mejri", "Mnif", "Nasri", "Ouni", "Rekik", "Riahi", "Saidi", "Sassi", "Slimani", "Tlili", "Trabelsi", "Zaouali", "Zouari"];
const STREETS = ["rue de Marseille", "avenue Habib Bourguiba", "rue Ibn Khaldoun", "avenue de la Liberté", "rue du Lac Biwa", "rue de Palestine", "avenue Farhat Hached", "rue des Jasmins", "rue Ali Bach Hamba"];
const CITIES = [["Tunis", "1000"], ["Ariana", "2080"], ["La Marsa", "2070"], ["Ben Arous", "2013"], ["Le Bardo", "2000"], ["Carthage", "2016"], ["Ezzahra", "2034"], ["La Soukra", "2036"]];
/** Patients of each doctor (1 general medicine, 2 paediatrics, 3 cardiology, 4 gynaecology) and their ages. */
const PANELS = [[1, 80, [16, 82]], [2, 55, [0, 14]], [3, 45, [42, 86]], [4, 45, [19, 62]]];

// ---------------------------------------------------------------- visits: [reason, notes, diagnosis, summary, medicines]

const TA = () => `TA ${between(11, 14)}/${between(6, 8)}`;
const CASES = {
  1: [
    ["Fièvre et maux de gorge depuis 3 jours", () => `T° 38,${between(1, 9)} °C. Pharynx érythémateux, pas d'exsudat. Auscultation libre.`, "Angine virale", "Angine d'origine virale : repos, boissons, et paracétamol si besoin.", [["Paracétamol 1 g", "1 comprimé", "3 fois par jour", "5 jours", "Espacer les prises de 6 heures"]]],
    ["Toux grasse et rhume", () => `${TA()}, SpO2 98 %. Quelques ronchi diffus, pas de foyer.`, "Bronchite aiguë", "Bronchite simple, sans signe de gravité. Revenir si la fièvre persiste au-delà de 3 jours.", [["Acétylcystéine 600 mg", "1 sachet", "1 fois par jour", "6 jours", "Le matin"], ["Paracétamol 1 g", "1 comprimé", "si fièvre", "5 jours", null]]],
    ["Contrôle de tension", () => `${TA()} au repos, pouls ${between(62, 84)}/min. Poids stable.`, "Hypertension artérielle équilibrée", "Tension bien équilibrée. Continuer le traitement et l'activité physique.", [["Amlodipine 5 mg", "1 comprimé", "1 fois par jour", "3 mois", "Le soir"]]],
    ["Douleurs au bas du dos", () => `Contracture paravertébrale L4-L5, Lasègue négatif. EVA ${between(4, 7)}/10.`, "Lombalgie commune", "Mal de dos sans gravité : rester actif, éviter les charges lourdes pendant 2 semaines.", [["Ibuprofène 400 mg", "1 comprimé", "2 fois par jour", "5 jours", "Pendant les repas"], ["Thiocolchicoside 4 mg", "1 comprimé", "2 fois par jour", "5 jours", null]]],
    ["Suivi du diabète", () => `HbA1c ${between(6, 7)},${between(1, 9)} %. Glycémie à jeun 1,${between(10, 35)} g/L. Pieds sans lésion.`, "Diabète de type 2 équilibré", "Résultats satisfaisants. Prochain bilan sanguin dans 3 mois.", [["Metformine 850 mg", "1 comprimé", "2 fois par jour", "3 mois", "Au milieu des repas"]]],
    ["Fatigue depuis un mois", () => `${TA()}. Examen normal. Bilan demandé : NFS, ferritine, TSH.`, "Asthénie à explorer", "Examen rassurant. Une prise de sang est demandée pour chercher une carence.", null],
    ["Brûlures d'estomac", () => "Abdomen souple, sensibilité épigastrique. Pas de signe d'alarme.", "Reflux gastro-œsophagien", "Éviter les repas tardifs, le café et les plats épicés.", [["Oméprazole 20 mg", "1 gélule", "1 fois par jour", "4 semaines", "30 minutes avant le petit-déjeuner"]]],
    ["Certificat médical de sport", () => `${TA()}, auscultation cardiaque normale, test d'effort de Ruffier ${between(3, 7)}.`, "Pas de contre-indication à la pratique sportive", "Certificat remis, valable un an.", null],
    ["Nez bouché et éternuements", () => "Muqueuse nasale pâle, conjonctives discrètement injectées.", "Rhinite allergique", "Allergie saisonnière : aérer le matin et laver le nez au sérum physiologique.", [["Cétirizine 10 mg", "1 comprimé", "1 fois par jour", "1 mois", "Le soir"]]],
    ["Renouvellement d'ordonnance", () => `${TA()}, état général conservé, bonne observance.`, "Traitement chronique bien toléré", "Traitement reconduit à l'identique.", [["Lévothyroxine 75 µg", "1 comprimé", "1 fois par jour", "3 mois", "À jeun, 30 minutes avant le petit-déjeuner"]]],
  ],
  2: [
    ["Fièvre de l'enfant", () => `T° 38,${between(2, 9)} °C, bon état général, tympans normaux.`, "Virose saisonnière", "Infection virale sans gravité. Faire boire souvent et surveiller la température.", [["Paracétamol suspension buvable", "1 dose selon le poids", "4 fois par jour", "3 jours", "Espacer les prises de 6 heures"]]],
    ["Vaccin et visite de contrôle", () => `Poids et taille sur la courbe. Développement conforme à l'âge.`, "Examen pédiatrique normal", "Croissance régulière. Vaccin du calendrier national fait ce jour.", null],
    ["Mal à l'oreille", () => "Tympan droit bombé et congestif, tympan gauche normal.", "Otite moyenne aiguë", "Otite droite : terminer l'antibiotique même si la douleur disparaît.", [["Amoxicilline suspension 250 mg", "1 dose selon le poids", "2 fois par jour", "8 jours", "Agiter le flacon"]]],
    ["Toux nocturne", () => "Sibilants expiratoires bilatéraux, pas de tirage. SpO2 97 %.", "Asthme du nourrisson et de l'enfant, crise légère", "Crise légère. Utiliser la chambre d'inhalation comme montré en consultation.", [["Salbutamol 100 µg aérosol", "2 bouffées", "jusqu'à 4 fois par jour", "5 jours", "Avec la chambre d'inhalation"]]],
    ["Diarrhée et vomissements", () => "Pas de signe de déshydratation, abdomen souple.", "Gastro-entérite aiguë", "Donner la solution de réhydratation par petites gorgées. Consulter si l'enfant refuse de boire.", [["Solution de réhydratation orale", "1 sachet dans 200 ml", "à volonté", "3 jours", null]]],
    ["Plaques rouges sur la peau", () => "Lésions eczématiformes des plis des coudes et des genoux.", "Dermatite atopique", "Hydrater la peau tous les jours, bains courts et tièdes.", [["Crème émolliente", "1 application", "2 fois par jour", "1 mois", "Après le bain"]]],
  ],
  3: [
    ["Contrôle de tension", () => `TA ${between(13, 15)}/${between(7, 9)}, pouls régulier ${between(58, 78)}/min. ECG sinusal.`, "Hypertension artérielle", "Tension en amélioration. Réduire le sel et marcher 30 minutes par jour.", [["Ramipril 5 mg", "1 comprimé", "1 fois par jour", "3 mois", "Le matin"], ["Amlodipine 5 mg", "1 comprimé", "1 fois par jour", "3 mois", "Le soir"]]],
    ["Palpitations", () => "ECG : rythme sinusal, extrasystoles isolées. Holter demandé.", "Extrasystoles bénignes", "Palpitations sans gravité. Diminuer le café et le thé.", [["Bisoprolol 2,5 mg", "1 comprimé", "1 fois par jour", "1 mois", "Le matin"]]],
    ["Suivi après infarctus", () => `FEVG ${between(48, 58)} %. Pas de douleur thoracique. LDL 0,${between(52, 78)} g/L.`, "Cardiopathie ischémique stable", "Le cœur récupère bien. Ne jamais arrêter le traitement sans avis.", [["Acide acétylsalicylique 100 mg", "1 comprimé", "1 fois par jour", "3 mois", "Au déjeuner"], ["Atorvastatine 40 mg", "1 comprimé", "1 fois par jour", "3 mois", "Le soir"]]],
    ["Essoufflement à l'effort", () => "Auscultation sans souffle, pas d'œdème. Échographie cardiaque normale.", "Dyspnée d'effort, bilan cardiaque normal", "Le bilan du cœur est normal. Reprise progressive de l'activité physique.", null],
    ["Bilan avant sport", () => `ECG normal, épreuve d'effort négative à ${between(150, 210)} watts.`, "Bilan cardiologique normal", "Aucune contre-indication à l'effort.", null],
    ["Contrôle du cholestérol", () => `LDL 1,${between(20, 65)} g/L, HDL 0,${between(42, 58)} g/L.`, "Hypercholestérolémie", "Cholestérol encore un peu élevé : régime méditerranéen et contrôle dans 3 mois.", [["Rosuvastatine 10 mg", "1 comprimé", "1 fois par jour", "3 mois", "Le soir"]]],
  ],
  4: [
    ["Suivi gynécologique annuel", () => "Examen normal. Frottis réalisé, palpation mammaire sans anomalie.", "Examen gynécologique normal", "Examen normal. Le résultat du frottis arrive sous 2 semaines.", null],
    ["Suivi de grossesse", () => `${between(12, 34)} SA, ${TA()}, BCF perçus, hauteur utérine conforme.`, "Grossesse évolutive normale", "Grossesse normale. Prochaine visite dans 4 semaines.", [["Acide folique 0,4 mg", "1 comprimé", "1 fois par jour", "1 mois", null], ["Fer 80 mg", "1 comprimé", "1 fois par jour", "2 mois", "À distance du thé"]]],
    ["Règles douloureuses", () => "Échographie pelvienne sans particularité.", "Dysménorrhée primaire", "Prendre le traitement dès les premières douleurs.", [["Acide méfénamique 500 mg", "1 comprimé", "3 fois par jour", "3 jours", "Pendant les repas"]]],
    ["Renouvellement de contraception", () => `${TA()}, pas de facteur de risque vasculaire.`, "Contraception bien tolérée", "Contraception reconduite pour 6 mois.", [["Lévonorgestrel / éthinylestradiol", "1 comprimé", "1 fois par jour", "6 mois", "À heure fixe"]]],
    ["Cycles irréguliers", () => "Échographie : endomètre fin. Bilan hormonal demandé.", "Troubles du cycle à explorer", "Un bilan hormonal est demandé, à faire au 3e jour du cycle.", null],
    ["Bouffées de chaleur", () => `${TA()}, examen normal.`, "Ménopause", "Symptômes liés à la ménopause. Activité physique et sommeil régulier conseillés.", [["Calcium 500 mg / vitamine D3", "1 comprimé", "2 fois par jour", "3 mois", null]]],
  ],
};
/** The visits of the main demo patient, in the order of her appointments (seed-demo.sql). */
const MAIN = [
  ["Toux sèche et gêne respiratoire", "Sibilants discrets en fin d'expiration. SpO2 97 %. DEP 380 L/min.", "Asthme intermittent, exacerbation légère", "Asthme léger réveillé par le pollen. Garder l'inhalateur à portée de main.", [["Salbutamol 100 µg aérosol", "2 bouffées", "en cas de gêne", "3 mois", "Ne pas dépasser 8 bouffées par jour"]]],
  ["Contrôle de l'asthme", "Plus de sibilants. DEP 430 L/min. Technique d'inhalation correcte.", "Asthme bien contrôlé", "Bon contrôle. Garder le même traitement de fond.", [["Budésonide 200 µg", "1 inhalation", "2 fois par jour", "3 mois", "Se rincer la bouche après la prise"]]],
  ["Palpitations au repos", "ECG sinusal 76/min, échographie cardiaque normale.", "Palpitations sans cardiopathie", "Le cœur est sain. Diminuer le café et revoir si les palpitations reviennent.", null],
  ["Fatigue et vertiges", "TA 11/7. Conjonctives pâles. Ferritine 9 µg/L, Hb 11,2 g/dL.", "Anémie par carence en fer", "Manque de fer, fréquent et facile à corriger. Contrôle sanguin dans 3 mois.", [["Fer 80 mg", "1 comprimé", "1 fois par jour", "3 mois", "Le matin, à distance du thé et du café"], ["Vitamine C 500 mg", "1 comprimé", "1 fois par jour", "1 mois", null]]],
  ["Suivi gynécologique annuel", "Examen normal. Frottis réalisé.", "Examen gynécologique normal", "Examen normal, frottis à refaire dans 3 ans.", null],
  ["Contrôle après traitement par fer", "TA 12/7, pouls 72/min. Ferritine 31 µg/L, Hb 12,8 g/dL.", "Anémie en voie de correction", "Le traitement fonctionne : le continuer encore 2 mois.", [["Fer 80 mg", "1 comprimé", "1 fois par jour", "2 mois", "Le matin, à distance du thé et du café"]]],
];
const HISTORY = {
  1: [["MEDICAL_ANTECEDENT", "Hypertension artérielle suivie depuis 2019"], ["MEDICAL_ANTECEDENT", "Diabète de type 2 diagnostiqué en 2021"], ["ALLERGY", "Allergie aux acariens"], ["ALLERGY", "Intolérance à l'aspirine : urticaire"], ["SURGICAL_ANTECEDENT", "Appendicectomie en 2008"], ["FAMILY_ANTECEDENT", "Père diabétique"], ["TREATMENT", "Lévothyroxine 75 µg par jour"], ["OTHER", "Ancien fumeur, sevré en 2020"]],
  2: [["ALLERGY", "Allergie aux protéines de lait de vache, résolue"], ["MEDICAL_ANTECEDENT", "Bronchiolite à 6 mois"], ["OTHER", "Né à terme, vaccinations à jour"], ["FAMILY_ANTECEDENT", "Mère asthmatique"], ["MEDICAL_ANTECEDENT", "Eczéma depuis l'âge de 2 ans"]],
  3: [["MEDICAL_ANTECEDENT", "Infarctus du myocarde en 2022, un stent"], ["TREATMENT", "Atorvastatine 40 mg par jour"], ["FAMILY_ANTECEDENT", "Frère : infarctus avant 55 ans"], ["ALLERGY", "Allergie aux produits de contraste iodés"], ["MEDICAL_ANTECEDENT", "Hypertension artérielle depuis 2015"]],
  4: [["SURGICAL_ANTECEDENT", "Césarienne en 2018"], ["MEDICAL_ANTECEDENT", "Migraine sans aura"], ["FAMILY_ANTECEDENT", "Mère : cancer du sein à 61 ans"], ["ALLERGY", "Allergie à la pénicilline : éruption"], ["TREATMENT", "Acide folique"]],
};
const MAIN_HISTORY = [["ALLERGY", "Pénicilline : éruption cutanée en 2014"], ["MEDICAL_ANTECEDENT", "Asthme intermittent depuis l'enfance"], ["SURGICAL_ANTECEDENT", "Appendicectomie en 2011"], ["FAMILY_ANTECEDENT", "Mère : hypertension artérielle"], ["TREATMENT", "Budésonide 200 µg, 2 fois par jour"]];

// ---------------------------------------------------------------- documents (a one-page PDF per file)

/** A minimal PDF in Helvetica; the text must stay within Latin-1. */
export function pdf(lines) {
  const esc = (s) => s.replace(/[\\()]/g, "\\$&");
  const text = `BT /F1 12 Tf 60 780 Td 20 TL ${lines.map((l, i) => `${i === 0 ? "/F1 18 Tf" : "/F1 12 Tf"} (${esc(l)}) Tj T*`).join(" ")} ET`;
  const objects = ["<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
    `<< /Length ${Buffer.byteLength(text, "latin1")} >>\nstream\n${text}\nendstream`,
    "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"];
  let out = "%PDF-1.4\n";
  const offsets = objects.map((o, i) => { const at = Buffer.byteLength(out, "latin1"); out += `${i + 1} 0 obj\n${o}\nendobj\n`; return at; });
  const xref = Buffer.byteLength(out, "latin1");
  out += `xref\n0 6\n0000000000 65535 f \n${offsets.map((o) => `${String(o).padStart(10, "0")} 00000 n \n`).join("")}trailer << /Size 6 /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF`;
  return Buffer.from(out, "latin1");
}
const NOTE = "Document fictif, créé pour la démonstration.";
const FILES = {
  lab: ["LAB_RESULT", "Bilan sanguin", "bilan-sanguin.pdf", ["Bilan sanguin", "", "Hémoglobine : 12,8 g/dL (12,0 - 16,0)", "Ferritine : 31 µg/L (15 - 150)", "Glycémie à jeun : 0,92 g/L (0,70 - 1,10)", "TSH : 2,1 mUI/L (0,4 - 4,0)", "", NOTE]],
  image: ["IMAGING", "Échographie cardiaque", "echographie-cardiaque.pdf", ["Échographie cardiaque", "", "Ventricule gauche de taille et de fonction normales.", "Fraction d'éjection : 62 %.", "Pas de valvulopathie.", "", NOTE]],
  report: ["REPORT", "Compte rendu de spécialiste", "compte-rendu.pdf", ["Compte rendu", "", "Patient adressé pour avis spécialisé.", "Examen clinique sans anomalie notable.", "Suivi habituel par le médecin traitant.", "", NOTE]],
};

// ---------------------------------------------------------------- output

const VISITS_PER_DOCTOR = 900;

function build(key, storage) {
  const q = (v) => (v === null || v === undefined ? "NULL" : typeof v === "number" ? String(v) : `'${String(v).replace(/'/g, "''")}'`);
  const text = (plain, column, id) => (plain ? `v2:${key.id}:${seal(key, plain, column, id).toString("base64")}` : null);
  const out = ["SET client_encoding = 'UTF8';",
    "CREATE TEMP TABLE demo_patient (n INT, panel INT, first_name TEXT, last_name TEXT, email TEXT, phone TEXT, birth_date DATE, address TEXT, city TEXT, postal_code TEXT);",
    "CREATE TEMP TABLE demo_visit (panel INT, seq INT, id UUID, reason TEXT, notes TEXT, diagnosis TEXT, summary TEXT, rx_id UUID, rx TEXT);",
    "CREATE TEMP TABLE demo_history (n INT, id UUID, category TEXT, content TEXT);",
    "CREATE TEMP TABLE demo_document (n INT, days_ago INT, by_patient BOOLEAN, id UUID, category TEXT, title TEXT, filename TEXT, size INT, sha256 TEXT, storage_key TEXT);"];
  const insert = (table, rows) => { for (let i = 0; i < rows.length; i += 200) out.push(`INSERT INTO ${table} VALUES\n${rows.slice(i, i + 200).map((r) => `(${r.map(q).join(",")})`).join(",\n")};`); };

  // Patient 1 is the main demo account.
  const patients = [[1, 1, "Nour", "Hamdi", "patient@demo.cabinet.invalid", "+21620000001", "1992-04-17", "12 rue des Jasmins", "La Marsa", "2070"]];
  const names = new Set(["Nour Hamdi"]);
  const year = new Date().getFullYear();
  for (const [panel, count, [youngest, oldest]] of PANELS) {
    for (let i = 0; i < count; i++) {
      let first, last;
      do { first = pick(panel === 4 || random() < 0.5 ? WOMEN : MEN); last = pick(LAST); } while (names.has(`${first} ${last}`));
      names.add(`${first} ${last}`);
      const id = patients.length + 1;
      const [city, postal] = pick(CITIES);
      const birth = `${year - 1 - between(youngest, oldest)}-${String(between(1, 12)).padStart(2, "0")}-${String(between(1, 28)).padStart(2, "0")}`;
      patients.push([id, panel, first, last, `${first}.${last}@demo.cabinet.invalid`.toLowerCase().replace(/ /g, ""), `+21620000${String(id).padStart(3, "0")}`, birth, `${between(1, 90)} ${pick(STREETS)}`, city, postal]);
    }
  }
  insert("demo_patient", patients);

  const visit = (panel, seq, [reason, notes, diagnosis, summary, medicines]) => {
    const id = randomUUID(), rx = medicines ? randomUUID() : null;
    const items = medicines?.map(([medication, dosage, frequency, duration, instructions]) => ({ medication, dosage, frequency, duration, instructions }));
    return [panel, seq, id, text(reason, "consultation.reason", id), text(typeof notes === "function" ? notes() : notes, "consultation.notes", id),
      text(diagnosis, "consultation.diagnosis", id), text(summary, "consultation.patient_summary", id), rx, rx && text(JSON.stringify(items), "prescription.content", rx)];
  };
  insert("demo_visit", MAIN.map((c, i) => visit(0, i + 1, c)));
  for (const [panel] of PANELS) insert("demo_visit", Array.from({ length: VISITS_PER_DOCTOR }, (_, i) => visit(panel, i + 1, pick(CASES[panel]))));

  const history = [];
  for (const [id, panel] of patients) {
    const entries = id === 1 ? MAIN_HISTORY : [...HISTORY[panel]].sort(() => random() - 0.5).slice(0, between(1, 3));
    for (const [category, content] of entries) { const row = randomUUID(); history.push([id, row, category, text(content, "medical_history_entry.content", row)]); }
  }
  insert("demo_history", history);

  mkdirSync(storage, { recursive: true });
  const documents = [[1, 12, false, "lab"], [1, 58, false, "image"], [1, 90, true, "report"], ...patients.slice(1).filter(([id]) => id % 6 === 0).map(([id, panel]) => [id, between(2, 80), false, panel === 3 ? "image" : pick(["lab", "report"])])];
  insert("demo_document", documents.map(([id, days, byPatient, kind]) => {
    const [category, title, filename, lines] = FILES[kind];
    const content = pdf(lines), row = randomUUID(), storageKey = randomBytes(16).toString("hex");
    writeFileSync(join(storage, `${storageKey}.enc`), Buffer.concat([Buffer.from(`v2:${key.id}:`), seal(key, content, "medical_document.file", row)]));
    return [id, days, byPatient, row, category, text(title, "medical_document.title", row), text(filename, "medical_document.original_filename", row), content.length, createHash("sha256").update(content).digest("hex"), storageKey];
  }));
  out.push("\\ir seed-demo.sql", "");
  return out.join("\n");
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [config, storage, output] = process.argv.slice(2);
  if (!output) throw new Error("usage: node demo-data.mjs <application-local.yml> <documents folder> <output.sql>");
  writeFileSync(output, build(activeKey(readFileSync(config, "utf8")), storage));
}
