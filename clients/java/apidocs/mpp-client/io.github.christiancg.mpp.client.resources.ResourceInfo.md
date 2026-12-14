A resource as listed.

@param name its name
@param kind `config`, `secret` or `service`
@param description its description
@param enabled whether scripts can reach it
@param version its version
@param createdAt when it was first saved
@param updatedAt when it was last saved
@param updatedBy who saved it last
@param disabledReason why the server disabled it
@param value a config's value, present only when values were asked for
@param hasValue whether a secret holds a value; its value is never returned
@param options a service's options, as they were saved
@param exports the functions a service exports to its callers
@param definer who saved a service, whose authority it runs with
@param source a service's source, present only when values were asked for
@param instance a service's instance on the node that answered
@param raw the row as the server sent it
