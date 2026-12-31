FROM alpine:3.22

RUN apk add --no-cache wrk

COPY requests.lua /requests.lua
ENTRYPOINT ["wrk"]
