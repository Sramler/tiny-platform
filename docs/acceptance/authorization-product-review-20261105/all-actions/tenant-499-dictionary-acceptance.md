# Existing tenant actor: 499 projection and dictionary acceptance

Normal password login with tenantCode=default succeeded as actor1/TENANT1, without bypassing MFA or changing factors. No role/source/account configuration changed.

`tenant-existing-baseline.json` records the actual parent `/system/user` UI-action projection. It returned200 and included create/edit/view/roles, **not** `memberships`. `/sys/tenant-memberships?page=0&size=5` returned403. The existing actor's published permissions include membership read/remove/resume/suspend but not identity:membership:list. Therefore the new registration does not establish this actor has the entry or list authority, and the membership scenario is not passed. Do not resolve this by silently granting an entry or permission.

`tenant-dictionary-69db7a6521ba.json` records one dedicated custom type and item through formal `/dict` APIs. Baseline unique-code total0; type/item creation201; type name and item label updates204; detail, filtered list, code lookup and current types200; the item belongs to tenant1; type/item deletion204; subsequent details404; final unique-code total0; cleanupErrors/unresolved empty.

The actor does not possess dict:overlay:create/update/delete. No platform baseline was created and no shared baseline or existing tenant overlay was modified to manufacture a positive result. Overlay create/update/delete remains unaccepted under the existing authority. This limitation is distinct from the successful tenant custom dictionary CRUD.

`verify-tenant-dictionary.py` preserves the known data IDs and compensates independently in finally; any403 aborts the corresponding write path rather than acquiring new authority. No direct SQL writes were used.
