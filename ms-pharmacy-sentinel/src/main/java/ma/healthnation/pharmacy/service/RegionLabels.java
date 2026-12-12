package ma.healthnation.pharmacy.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Display names of the 12 regions of Morocco, keyed by the region codes stored in pharmacy_office. */
public final class RegionLabels {
    private static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        LABELS.put("TANGER-TETOUAN-AL-HOCEIMA", "Tanger-Tétouan-Al Hoceïma");
        LABELS.put("ORIENTAL", "L’Oriental");
        LABELS.put("FES-MEKNES", "Fès-Meknès");
        LABELS.put("RABAT-SALE-KENITRA", "Rabat-Salé-Kénitra");
        LABELS.put("BENI-MELLAL-KHENIFRA", "Béni Mellal-Khénifra");
        LABELS.put("CASABLANCA-SETTAT", "Casablanca-Settat");
        LABELS.put("MARRAKECH-SAFI", "Marrakech-Safi");
        LABELS.put("DRAA-TAFILALET", "Drâa-Tafilalet");
        LABELS.put("SOUSS-MASSA", "Souss-Massa");
        LABELS.put("GUELMIM-OUED-NOUN", "Guelmim-Oued Noun");
        LABELS.put("LAAYOUNE-SAKIA-EL-HAMRA", "Laâyoune-Sakia El Hamra");
        LABELS.put("DAKHLA-OUED-ED-DAHAB", "Dakhla-Oued Ed-Dahab");
    }

    private RegionLabels() {}

    public static String label(String code) {
        return code == null ? "Non renseignée" : LABELS.getOrDefault(code.toUpperCase(), code);
    }

    /** The 12 official regions, in official order, followed by any other code found in the data. */
    public static List<String> codesWith(Collection<String> found) {
        var codes = new ArrayList<>(LABELS.keySet());
        found.stream().filter(code -> code != null && !LABELS.containsKey(code.toUpperCase()))
                .distinct().sorted().forEach(codes::add);
        return codes;
    }
}
