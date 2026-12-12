package com.g1.msidentiteins.service.compte;

import com.g1.msidentiteins.entity.Role;
import com.g1.msidentiteins.entity.StatutCompte;
import com.g1.msidentiteins.entity.User;
import com.g1.msidentiteins.mapper.CompteMapper;
import com.g1.msidentiteins.repository.UserRepository;
import com.g1.msidentiteins.web.dto.compte.CompteCreateRequest;
import com.g1.msidentiteins.web.dto.compte.CompteUpdateRequest;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/**
 * Account ({@code users}) logic shared by every account service. Always called inside the calling
 * service's transaction, with the role that service manages (never a role from a request).
 * <p>
 * One person = one account, identified by its CIN, holding one or more roles. Creating an account
 * for a CIN that already has one adds the role to it. SUPER_ADMIN accounts are separate,
 * administrator-only accounts ({@link SuperAdminService}).
 */
@Component
public class CompteSupport {

    private final UserRepository users;
    private final CompteMapper compteMapper;
    private final CurrentActor currentActor;

    public CompteSupport(UserRepository users, CompteMapper compteMapper, CurrentActor currentActor) {
        this.users = users;
        this.compteMapper = compteMapper;
        this.currentActor = currentActor;
    }

    /**
     * The account of this CIN with {@code role} added, or a new account (lower-case unique e-mail,
     * upper-case unique CIN, ACTIF, no password) holding only {@code role}.
     * <ul>
     *     <li>existing account: its e-mail must be the one sent (409 EMAIL_DIFFERENT_POUR_CE_CIN), it
     *     must not already have the role (409 ROLE_DEJA_ATTRIBUE) nor be a SUPER_ADMIN account (422);
     *     its other fields are kept; it must be ACTIF (422 COMPTE_INACTIF: a deactivated account keeps
     *     its old roles, so adding one would silently bring them back);</li>
     *     <li>new account: the e-mail must be unused (409 EMAIL_DEJA_UTILISE).</li>
     * </ul>
     * A caller limited to the pharmacist-creation scope (G2 Sentinel without the association scope)
     * may only create new accounts: an existing CIN is refused (409 CIN_DEJA_UTILISE) instead of
     * getting the role added. With the association scope, the rules above apply as for any caller.
     */
    public User createOrAddRole(Role role, CompteCreateRequest request) {
        if (role == Role.SUPER_ADMIN) {
            throw CompteErrors.compteAdministrateurExclusif();
        }
        String cin = normaliseCin(request.cin());
        String email = normaliseEmail(request.email());
        Optional<User> existing = users.findByCin(cin);
        if (existing.isPresent() && currentActor.isLimitedToNewPharmacists()) {
            throw CompteErrors.cinDejaUtilise();
        }
        if (existing.isPresent()) {
            User user = existing.get();
            if (!user.getEmail().equals(email)) {
                throw CompteErrors.emailDifferentPourCeCin();
            }
            if (user.hasRole(Role.SUPER_ADMIN)) {
                throw CompteErrors.compteAdministrateurExclusif();
            }
            if (user.hasRole(role)) {
                throw CompteErrors.roleDejaAttribue(role);
            }
            if (user.getStatutCompte() != StatutCompte.ACTIF) {
                throw CompteErrors.compteInactif();
            }
            user.addRole(role);
            touch(user);
            return user;
        }
        if (users.existsByEmailIgnoreCase(email)) {
            throw CompteErrors.emailDejaUtilise();
        }
        User user = compteMapper.toUser(request);
        user.setCin(cin);
        user.setEmail(email);
        user.addRole(role);
        user.setStatutCompte(StatutCompte.ACTIF);
        String actor = currentActor.id();
        user.setCreatedBy(actor);
        user.setUpdatedBy(actor);
        return users.save(user);
    }

    /** The account with this id if it exists AND has this role; otherwise 404 (same answer for both). */
    public User requireUser(Role role, Long id) {
        return users.findById(id)
                .filter(user -> user.hasRole(role))
                .orElseThrow(() -> CompteErrors.compteIntrouvable(id));
    }

    /**
     * Partial update of the common fields (null = unchanged), shared by all the account's roles: a
     * new e-mail or CIN must be unused.
     */
    public void applyCompteUpdate(User user, CompteUpdateRequest request) {
        if (request != null) {
            if (request.email() != null) {
                String email = normaliseEmail(request.email());
                if (!email.equals(user.getEmail()) && users.existsByEmailIgnoreCase(email)) {
                    throw CompteErrors.emailDejaUtilise();
                }
                user.setEmail(email);
            }
            if (request.cin() != null) {
                String cin = normaliseCin(request.cin());
                if (!cin.equals(user.getCin()) && users.existsByCin(cin)) {
                    throw CompteErrors.cinDejaUtilise();
                }
                user.setCin(cin);
            }
            compteMapper.updateUser(request, user);
        }
        touch(user);
    }

    /**
     * Takes {@code role} away from the account. Returns true if it was the account's last role: the
     * role is then kept (the account stays listed under it) and the whole account is deactivated.
     */
    public boolean removeRole(User user, Role role) {
        if (user.getRoles().size() <= 1) {
            deactivate(user);
            return true;
        }
        user.removeRole(role);
        touch(user);
        return false;
    }

    /** Soft delete of the whole account: it can no longer log in. */
    public void deactivate(User user) {
        user.setStatutCompte(StatutCompte.INACTIF);
        touch(user);
    }

    /** The account holding this CIN (any role, patients and super admins included), if any. */
    public Optional<User> findByCin(String cin) {
        return users.findByCin(normaliseCin(cin));
    }

    public void touch(User user) {
        user.setUpdatedBy(currentActor.id());
    }

    public static String normaliseEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public static String normaliseCin(String cin) {
        return cin.trim().toUpperCase(Locale.ROOT);
    }
}
