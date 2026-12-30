A trigger as listed.

@param name its name
@param collection its collection, when listed for a whole project
@param events the events it fires on
@param procedureName the procedure it runs
@param timing `AFTER` or `BEFORE`
@param mode `DOCUMENT` or `BATCH`
@param timeoutMs its own run timeout in milliseconds, 0 when it uses the server's `triggerTimeoutMs`
@param enabled whether it fires
@param version its version
@param definer whose authority it runs with
@param raw the row as the server sent it
