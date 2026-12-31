local threads = 0

local function read(docs)
  return wrk.format("GET", "/bench/docs/d" .. math.random(0, docs - 1))
end

local function list(limit)
  return function(_, categories)
    local category = math.random(0, categories - 1)
    return wrk.format("GET", string.format("/bench/docs?category=cat-%05d&limit=%d", category, limit))
  end
end

local function save()
  local n = math.random(0, 9999999)
  local body = string.format(
    '{"name":"name-%d","category":"new-%05d","price":%.2f,"qty":%d,"active":true,'
      .. '"created":"2026-12-31T00:00:00Z","payload":"%s"}',
    n, n % 100000, math.random() * 1000, n % 97, payload)
  return wrk.format("POST", "/bench/docs", { ["Content-Type"] = "application/json" }, body)
end

local builders = { read = read, list20 = list(20), list100 = list(100), save = save }

function setup(thread)
  threads = threads + 1
  thread:set("id", threads)
end

function init(args)
  build = builders[args[1]]
  docs = tonumber(args[2])
  categories = tonumber(args[3])
  payload = string.rep("0123456789abcdef", 32)
  math.randomseed(id * 7919 + 42)
  for _ = 1, 10 do
    math.random()
  end
end

function request()
  return build(docs, categories)
end

function done(summary, latency)
  local errors = summary.errors
  io.write(string.format(
    "RESULT requests=%d us=%d p50=%.3f p99=%.3f max=%.3f bad_status=%d dropped=%d\n",
    summary.requests, summary.duration, latency:percentile(50) / 1000, latency:percentile(99) / 1000,
    latency.max / 1000, errors.status, errors.connect + errors.read + errors.write + errors.timeout))
end
