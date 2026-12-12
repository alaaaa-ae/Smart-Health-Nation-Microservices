"""Contrôle d'accès par rôle (403).

La liste des rôles attendus provient de l'environnement (jamais en dur) : elle
peut contenir plusieurs rôles séparés par des virgules ; n'importe lequel suffit.
Un jeton valide sans le rôle attendu lève un HTTP 403.
"""

from __future__ import annotations

from collections.abc import Callable, Iterable
from typing import Any

from fastapi import Depends, HTTPException, status

from app.config import get_roles_claim
from app.security.jwt_auth import verify_jwt


def require_role(
    role_getter: Callable[[], str | Iterable[str]],
) -> Callable[..., dict[str, Any]]:
    """Fabrique une dépendance FastAPI exigeant l'un des rôles attendus.

    ``role_getter`` est appelé à chaque requête : modifier la variable
    d'environnement prend effet sans redémarrer le service.
    """

    def _check_role(claims: dict[str, Any] = Depends(verify_jwt)) -> dict[str, Any]:
        attendus = role_getter()
        if isinstance(attendus, str):
            roles_attendus = [item.strip() for item in attendus.split(",") if item.strip()]
        else:
            roles_attendus = [str(item).strip() for item in attendus if str(item).strip()]

        roles_claim = get_roles_claim()
        roles = claims.get(roles_claim)
        # Comparaison insensible à la casse : MEDECIN et medecin sont équivalents.
        roles_presentes = (
            {str(role).strip().lower() for role in roles if role is not None}
            if isinstance(roles, list)
            else set()
        )
        roles_attendus_normalises = {role.lower() for role in roles_attendus}
        if not (roles_presentes & roles_attendus_normalises):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Rôle insuffisant",
            )
        return claims

    return _check_role
