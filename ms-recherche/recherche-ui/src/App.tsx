import { Navigate, Route, Routes } from "react-router-dom";
import Layout from "./components/layout/Layout";
import RequireRole from "./auth/RequireRole";
import RequireProfil from "./auth/RequireProfil";

// Espace Chercheur
import ChercheurAccueilPage from "./pages/chercheur/ChercheurAccueilPage";
import SoumissionProjetPage from "./pages/chercheur/SoumissionProjetPage";
import SuiviProjetsPage from "./pages/chercheur/SuiviProjetsPage";
import ProjetDetailPage from "./pages/chercheur/ProjetDetailPage";
import CohortesPage from "./pages/chercheur/CohortesPage";
import ExtractionPage from "./pages/chercheur/ExtractionPage";
import RegistresPage from "./pages/chercheur/RegistresPage";
import ProfilPage from "./pages/chercheur/ProfilPage";

// Espace Comité
import ComiteAccueilPage from "./pages/comite/ComiteAccueilPage";
import DemandesPage from "./pages/comite/DemandesPage";
import DemandeDetailPage from "./pages/comite/DemandeDetailPage";
import DecisionPage from "./pages/comite/DecisionPage";

export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>

        {/* Espace Chercheur — accès libre après vérification du rôle */}
        <Route path="/chercheur" element={<RequireRole role="CHERCHEUR" />}>
          {/* Formulaire profil : accessible sans vérification de profil (c'est lui qui le crée) */}
          <Route path="profil" element={<ProfilPage />} />
          {/* Toutes les autres pages nécessitent un profil existant */}
          <Route element={<RequireProfil />}>
            <Route index element={<ChercheurAccueilPage />} />
            <Route path="projets/nouveau" element={<SoumissionProjetPage />} />
            <Route path="projets" element={<SuiviProjetsPage />} />
            <Route path="projets/:id" element={<ProjetDetailPage />} />
            <Route path="cohortes" element={<CohortesPage />} />
            <Route path="extraction" element={<ExtractionPage />} />
            <Route path="registres" element={<RegistresPage />} />
          </Route>
        </Route>

        {/* Espace Comité */}
        <Route path="/comite" element={<RequireRole role="COMITE_RECHERCHE" />}>
          <Route index element={<ComiteAccueilPage />} />
          <Route path="demandes" element={<DemandesPage />} />
          <Route path="demandes/:id" element={<DemandeDetailPage />} />
          <Route path="demandes/:id/decision" element={<DecisionPage />} />
        </Route>

        <Route path="*" element={<Navigate to="/chercheur" replace />} />
      </Route>
    </Routes>
  );
}
