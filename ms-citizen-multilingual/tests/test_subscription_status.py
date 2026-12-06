from app.storage.memory import MemorySubscriptionStore


def test_every_channel_is_active_at_creation() -> None:
    store = MemorySubscriptionStore()
    web = store.create(language="fr", province_code="TET", channel="web", destination="Tétouan")
    sms = store.create(language="fr", province_code="TET", channel="sms", destination="+212600000000")
    email = store.create(language="fr", province_code="TET", channel="email", destination="a@b.co")
    push = store.create(language="fr", province_code="TET", channel="push", destination="123456")

    assert {web.status, sms.status, email.status, push.status} == {"ACTIVE"}


def test_dispatch_selection_requires_a_matching_zone() -> None:
    store = MemorySubscriptionStore()
    web = store.create(language="fr", province_code="TET", channel="web", destination="Tétouan")
    sms = store.create(language="fr", province_code="TET", channel="sms", destination="+212600000000")
    email = store.create(language="fr", province_code="TET", channel="email", destination="a@b.co")
    push = store.create(language="fr", province_code="TET", channel="push", destination="123456")

    matched = store.list_matching("TET")
    assert {record.channel for record in matched} == {"web", "sms", "email", "push"}

    # Another zone is excluded.
    other = store.create(language="fr", province_code="RAB", channel="web", destination="Rabat")
    assert other.id not in {record.id for record in store.list_matching("TET")}

    # The language filter only narrows the matches.
    assert {record.id for record in store.list_matching("TET", "fr")} == {
        web.id, sms.id, email.id, push.id
    }
    arabic = store.create(language="ar", province_code="TET", channel="web", destination="Tétouan")
    assert arabic.id not in {record.id for record in store.list_matching("TET", "fr")}
