import type { AccessibleSpace } from "../types/auth";

export interface WorkspaceContent {
  description: string;
  metrics: { label: string; value: number }[];
}

export interface RecentActivity {
  title: string;
  path: string;
  date: string;
}

export const MOCK_WORKSPACE_CONTENT: Record<string, WorkspaceContent> = {
  "/chercheur": {
    description:
      "Retrouvez vos études et suivez leur avancement depuis un espace dédié à la recherche.",
    metrics: [
      { label: "Études en cours", value: 4 },
      { label: "Publications", value: 12 },
    ],
  },
  "/comite": {
    description:
      "Consultez les dossiers soumis et préparez les prochaines évaluations du comité.",
    metrics: [
      { label: "Dossiers à évaluer", value: 8 },
      { label: "Réunions à venir", value: 2 },
    ],
  },
  "/admin": {
    description:
      "Créez les comptes des professionnels, attribuez les rôles et gérez les affectations aux établissements.",
    metrics: [],
  },
};

const hoursAgo = (hours: number) =>
  new Date(Date.now() - hours * 60 * 60 * 1000).toISOString();

export const MOCK_RECENT_ACTIVITY: RecentActivity[] = [
  {
    title: "Protocole de recherche clinique",
    path: "/chercheur",
    date: hoursAgo(2),
  },
  {
    title: "Dossier d’évaluation en attente",
    path: "/comite",
    date: hoursAgo(8),
  },
  {
    title: "Suivi de l’étude multicentrique",
    path: "/chercheur",
    date: hoursAgo(26),
  },
  {
    title: "Ordre du jour de la prochaine séance",
    path: "/comite",
    date: hoursAgo(31),
  },
  {
    title: "Mise à jour des données d’étude",
    path: "/chercheur",
    date: hoursAgo(52),
  },
  {
    title: "Avis sur un dossier de recherche",
    path: "/comite",
    date: hoursAgo(73),
  },
];

export function getRecentActivities(
  spaces: AccessibleSpace[],
): RecentActivity[] {
  const allowedPaths = new Set(spaces.map((space) => space.path));
  return MOCK_RECENT_ACTIVITY.filter((activity) =>
    allowedPaths.has(activity.path),
  ).slice(0, 3);
}
