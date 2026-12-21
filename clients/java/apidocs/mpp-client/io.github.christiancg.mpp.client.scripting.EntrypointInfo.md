An entrypoint as listed.

@param name its name
@param method the HTTP method it answers
@param path its path template
@param url the path it answers on, under the project
@param procedureName the procedure it calls
@param timeoutMs a call's timeout, 0 for the server's default
@param enabled whether it answers
@param live whether it answers with a Server-Sent Events stream
@param version its version
@param definer whose authority it runs with
@param description its description
@param disabledReason why the server disabled it
@param raw the row as the server sent it
