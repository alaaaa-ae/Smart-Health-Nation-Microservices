from fastapi import APIRouter

from .container import get_container
from .models import AssistantRequest, AssistantResponse, KnowledgeSource, SourceRef

router = APIRouter(prefix="/api/v1/citizen/assistant", tags=["assistant"])


@router.post("/chat", response_model=AssistantResponse)
def chat(payload: AssistantRequest) -> AssistantResponse:
    reply = get_container().assistant.answer(
        payload.message,
        payload.language.value,
        [(turn.role, turn.text) for turn in payload.history],
        pending=payload.pending,
    )
    return AssistantResponse(
        message=reply.message,
        provider=reply.provider,
        grounded=reply.grounded,
        safety_notice=reply.safety_notice,
        sources=[
            SourceRef(
                document_id=source.document_id,
                title=source.title,
                chunk_index=source.chunk_index,
            )
            for source in reply.sources
        ],
        pending=reply.pending,
        action=reply.action,
        suggestions=list(reply.suggestions),
        language=reply.language,
    )


@router.get("/sources", response_model=list[KnowledgeSource])
def list_sources() -> list[KnowledgeSource]:
    return [
        KnowledgeSource(
            document_id=document.document_id,
            title=document.title,
            language=document.language,
            version=document.version,
            status=document.status,
            chunk_count=document.chunk_count,
        )
        for document in get_container().assistant.documents
    ]
