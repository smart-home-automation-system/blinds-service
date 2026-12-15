# blinds-service

[![CI](https://github.com/smart-home-automation-system/blinds-service/actions/workflows/CI.yml/badge.svg)](https://github.com/smart-home-automation-system/blinds-service/actions/workflows/CI.yml)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_blinds-service&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_blinds-service)
[![Vulnerabilities](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_blinds-service&metric=vulnerabilities)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_blinds-service)

![GitHub Release Date - Published_At](https://img.shields.io/github/release-date/smart-home-automation-system/blinds-service?style=plastic)
![GitHub Release](https://img.shields.io/github/v/release/smart-home-automation-system/blinds-service?style=plastic)

---

![GitHub top language](https://img.shields.io/github/languages/top/smart-home-automation-system/blinds-service?style=plastic)
![Java](https://img.shields.io/badge/java-21-yellow?style=plastic)
![SpringBoot](https://img.shields.io/badge/SpringBoot-4.2.0-blue?style=plastic)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_blinds-service&metric=coverage)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_blinds-service)
[![Lines of Code](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_blinds-service&metric=ncloc)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_blinds-service)

![GitHub issues](https://img.shields.io/github/issues/smart-home-automation-system/blinds-service?style=plastic)
![GitHub contributors](https://img.shields.io/github/contributors/smart-home-automation-system/blinds-service?style=plastic)
![GitHub pull requests](https://img.shields.io/github/issues-pr-raw/smart-home-automation-system/blinds-service?style=plastic)

![GitHub last commit](https://img.shields.io/github/last-commit/smart-home-automation-system/blinds-service?style=plastic)
![GitHub commit activity](https://img.shields.io/github/commit-activity/m/smart-home-automation-system/blinds-service?style=plastic)

---


# Description

The roller shutters of the house: moving them, knowing where they really are and running them
on schedules that take the weather into account (epic HAS-242). The blinds are Eaton devices,
driven through `amx-service`, and Shelly devices.

Since HAS-244 the service **moves the blinds on command**, and since HAS-245 it **knows the
real state of every blind**, whoever moved it — the Shelly app, a wall button, an AMX panel or
the service itself. Since HAS-246 it **stores the schedules** the dashboard edits, and since
HAS-247 **runs them every minute** from the calendar of the house, the sun and the weather; since
HAS-290 a schedule also reads **the window of each blind** from its own sensors, and a window may
run past midnight.
There are no overrides of a resident yet (HAS-248), and no wind and frost protection (HAS-249).

Everything is non-blocking (Spring WebFlux / Reactor):

- **The blinds come from the device registry** of `database-service`
  (`GET /home/device/registry?kind=blinds&enabled=true`), read at the start and every five
  minutes and kept in memory. A failed read keeps the last list (a WARN). A blind just
  registered is driven within five minutes; a blind switched off or removed is still driven
  for up to five minutes. A device the registry holds too little about (a Shelly without its
  address or generation, an Eaton device without its point) is skipped with a WARN.
- **Three kinds of actuator behind one driver interface**:
  - a Shelly Gen1 roller (`generation` 1): `GET /roller/<channel>?go=open|close|stop|to_pos`;
  - a Shelly Gen2+ cover: `Cover.Open|Close|Stop|GoToPosition` with `id = channel`;
  - an Eaton actuator: `POST /home/amx/eaton/blinds/{point}?command=` of `amx-service`. It has
    no positions, whatever the registry says.
- **A command is sent once and never repeated.** It writes no state: where a blind is comes
  only from what the devices report. Every command is logged at INFO with who asked for it
  (`source`).
- **The real state** of every blind is kept in memory and merged from what the devices
  report:
  - a **Shelly Gen2+ cover** publishes `<deviceId>/status/cover:<channel>` and
    `<deviceId>/online` over MQTT (decoded by `shelly-client`, matched by the `deviceId` of
    the registry); `Cover.GetStatus` of every cover every five minutes reconciles what a lost
    message left behind. Its reachability is what MQTT says;
  - a **Shelly Gen1 roller** is not on MQTT: `/status` of every roller every 60 s, and its
    `roller_open_url` / `roller_close_url` / `roller_stop_url` actions call
    `GET /home/blinds/events/gen1` (below). A roller that does not answer the poll becomes
    unreachable (WARN on the change, INFO on the return);
  - an **Eaton actuator** reports its status through `amx-service` (`eaton.blinds.<point>`):
    `1` opening, `2` closing, `0` stopped. That is its last movement — it never says where it
    stopped, so an Eaton blind has no position, and no `open` or `closed`. The group point 26
    (ALL) is not read. **An actuator does not always get the status of its start through**
    (HAS-291): when an open or a close of this service is followed by no movement within
    `blinds.eaton.confirm-after` (5 s), the actuator is asked for its status once
    (`POST /home/amx/eaton/blinds/{point}/status` of `amx-service`) and its answer is the
    movement. A stop that arrives within two minutes of such a command, with no movement
    reported in between, is the end of a movement in the commanded direction.
- **Every command waits for its answer** (HAS-250): a report of the device that shows the blind
  moving the commanded way or at its end (at rest for a stop, moving or at the position for a
  position) - within 60 s for a Gen2+ cover, two minutes for a Gen1 roller and an Eaton actuator.
  A blind already where the command asks waits for nothing (an Eaton open or close always waits).
  When nothing answers, the command is unconfirmed: a WARN, `lastCommandConfirmed: false` in the
  reads until a command is confirmed or the blind is reported to move, the state left as it was.
  **The third unconfirmed command in a row is an alert**, once, and not for a blind that does not
  answer at all - the availability monitor tells of that one.
- **The motor of a Gen1 roller is checked** (HAS-615): a Gen1 roller counts its position from time,
  so it reports a move whether its motor works or not (on 2026-12-15 Bedroom window main reported its
  morning move at 21.8 W and never moved). When a roller reports the start of a move that answers a
  command of this service, its `/status` is read once `blinds.motor.check-after` (3 s) later; still
  moving below `blinds.motor.min-power` (50 W - a working motor draws 120-180 W) is a motor that did
  not work: a WARN with the power, `lastCommandConfirmed: false` (counted in the run of unconfirmed
  commands; the rest that ends that move does not end the run - a confirmed command or a move no
  command started does), the position stored as the roller reports it, and an **alert on the first
  such move of a run** - none while the blind is unreachable. A roller already at rest, a read that
  failed, a power not reported and a move no command started (a wall button) are not judged; the
  command is then confirmed by its start as before. Nothing is retried.
- **Availability monitor** (HAS-250): every minute, the Shelly blinds. One unreachable for
  `blinds.monitor.offline-after` (5 min) - a Gen1 roller whose poll fails, a Gen2+ cover that
  left the broker - is an alert, reminded every `blinds.monitor.reminder-every` (1 h), with an
  info when it answers again; one message names every blind out. The open alerts are kept in
  the database, so a restart neither repeats nor forgets one. The Eaton blinds are not watched.
- **Who moved it** (`source`): a movement seen within two minutes of a command of this service
  takes the command's `source`; the rest that ends a movement keeps the source of that
  movement; otherwise it is the word of the Shelly device (`SHC` for the app, `button`,
  `http`, …) or `external`.
- **Device events** arrive from RabbitMQ, virtual host `/device` (user `device`), queue
  `device.prod.blinds` (`device.dev.blinds` in the `local` profile). The queue is bound to
  `amq.topic` with `#`, so it gets every event of every device — the status topics of the
  Shelly devices over MQTT and the `DeviceEvent` of the Eaton devices published by
  `amx-service` — about 130 a minute. Only those of a blind of the registry are read, by the
  routing key first. The listener acknowledges by hand with a prefetch of 3; an event that
  cannot be read is logged at ERROR and acknowledged.
- **Window sensors** (HAS-290): Shelly BLU Door/Window sensors, each a device of the kind
  `opening sensor` with a `bthome` binding, linked to the blinds of their window by
  `openingSensors` in the registry (`smart-home-sdk` 1.11.0). Their BTHome gateways (kind
  `bthome gateway`) are read at the start and every five minutes with `Shelly.GetComponents`:
  which `bthomesensor` component is the window (object `0x2D`) of which sensor, and the state each
  holds; between two reads the gateway publishes `<gatewayId>.status.bthomesensor:<id>` on every
  change, which arrives in the same queue. A sensor sends only when it changes, so **a state
  stands while its gateway confirms it** - by that read or by a publish - within
  `blinds.window.gateway-silent-after` (30 min, 10 min to 24 h; a bare number is minutes). The
  window of a blind is `open` when one of its sensors is open, `unknown` when one never reported
  or its gateway has been silent longer, `closed` when every one is closed, and `no sensor` -
  counted as closed - when the registry links none. A switched-off sensor is left out of its
  window. The Gen1 Door/Window 2 of the sauna entrance is not used (owner, 2026-10-17).
  **The last reading of every sensor survives a restart** (HAS-420): on 2026-11-10 a grid outage
  restarted the gateways and this service together, and the gateways brought back the "open" half
  of short open/close pairs with its old time. Every new reading (a new value, or the same value
  heard later - never a plain confirmation) is stored in `window_sensor_reading` (V6, one row per
  sensor) and read back at the start, before the first read of the gateways. A reading read back
  is **not known** until a gateway stands for it - a `window closed` condition never acts on it -
  and only the gateway's value is compared with it: an older one is ignored (an INFO once per
  sensor and start), an equal or newer one confirms or replaces it. A failed write is a WARN and
  never stops a read or the listener; the rows of a sensor gone from the registry go once the
  registry lists another set of sensors, never on an empty answer.
- **Notifications** go to the `notification` exchange of the virtual host `/notification`
  over a second connection (`NotificationPublisher` of `cholewa-commons`), named
  `<pod>/notification`: the alerts of the availability monitor, of the unconfirmed commands and of a
  motor that did not work.
- **Clients** of `database-service` (the device registry), `weather-service` and
  `amx-service`, each a `WebClient` over k8s DNS with its own connect and response timeouts
  (`internal.service.*`).
- **The schedules run in the memory of one instance**: the deployment is `Recreate` and never
  scaled; scheduling is off under the `test` profile. How they run is under Schedules.

# Run locally

- Build: `mvn verify` (JDK 21) **needs a running Docker**: the repository tests run on a
  PostgreSQL of Testcontainers. Without a Docker they fail, they are not skipped.
- Ports: local profile `6011` (management `8011`); in the deployed `home` profile the service
  listens on `6200` and Actuator on `8200` like every service in the cluster. The probes hit
  `/actuator/health/{readiness,liveness}` and Prometheus scrapes `/actuator/prometheus`.
- Profiles `home,local`. The broker is `localhost:5672`; without `rabbitmq-password` and
  `notification-rabbitmq-password` a local run starts with a dummy password and neither
  consumes nor publishes. In the `home` profile both variables are mandatory — without one
  the service does not start.
- **The place of the house**, for the sunrise and the sunset: `location-latitude` and
  `location-longitude` (degrees, north and east positive). Mandatory in every profile but
  `test` — they are not in the public configuration, the manifest gives them.
- The other services are called on their local ports: `database-service` 6005,
  `weather-service` 6010, `amx-service` 6001.
- `blinds.eaton.confirm-after` (default `PT5S`, 1 to 60 s, a bare number is seconds): how long
  the start of an Eaton movement is waited for before the actuator is asked for its status.
- `blinds.motor.check-after` (default `PT3S`, 1 to 10 s, a bare number is seconds) and
  `blinds.motor.min-power` (default `50`, 5 to 100 W): when the motor of a Gen1 roller is read after
  the start of a commanded move, and the least power of a motor that works.
- `blinds.monitor.offline-after` (default `PT5M`, 2 min to 2 h) and `blinds.monitor.reminder-every`
  (default `PT1H`, 15 min to 24 h), a bare number is minutes: when an unreachable Shelly blind is
  announced, and how often while it lasts.
- The database connection properties (`database-host`, `database-port`, `database-name`,
  `database-user`, `database-password`) are bound to the `database.*` prefix that
  `cholewa-commons` consumes; Flyway derives its JDBC URL from them (`--flyway-url=...`
  overrides it). Only `database.pool.max-size: 2` is pinned here, this service's share of the
  22 backend connections of the managed database.

# API

Base path `/home/blinds` (`spring.webflux.base-path`). Not routed by `api-gateway-service`
yet (HAS-251) — inside the cluster, or through a port-forward.

| Method | Path | Description |
|---|---|---|
| `GET` | `/home/blinds` | Every blind with its state, by room: `[{"room", "blinds": [...]}]`, the rooms in the order of the SDK |
| `GET` | `/home/blinds/rooms/{room}` | The blinds of one room: `{"room", "blinds": [...]}` |
| `GET` | `/home/blinds/{id}` | One blind (`id` of the device registry) |
| `GET` | `/home/blinds/events/gen1?device={id}&event=open\|close\|stop` | A Gen1 action: called by the roller itself, answers `204` |
| `POST` | `/home/blinds/{id}?command=open\|close\|stop&source=` | Move one blind (`id` of the device registry) |
| `POST` | `/home/blinds/{id}/position?value=0..100&source=` | Send a blind with `positioning` to a position, 0 closed, 100 open |
| `POST` | `/home/blinds/rooms/{room}?command=open\|close\|stop&source=` | Move every blind of a room, one after the other |
| `GET` | `/home/blinds/{id}/schedules` | The schedules that move one blind and what each makes of today: `scheduleId`, `name`, `enabled`, `action`, `position`, `window`, `decision`, and for this blind `firedAt` / `outcome` once it ran (HAS-232) |
| `PUT` | `/home/blinds/{id}/schedule-pause` | Pause every schedule of one blind until the next run the pause prevents: `204`; a second pause keeps the first (HAS-232) |
| `DELETE` | `/home/blinds/{id}/schedule-pause` | End the pause before that: `204`, also for a blind that is not paused |
| `GET` | `/home/blinds/schedules` | Every schedule, in the order they were created |
| `GET` | `/home/blinds/schedules/{id}` | One schedule |
| `GET` | `/home/blinds/schedules/{id}/today` | What the engine makes of a schedule today (below) |
| `POST` | `/home/blinds/schedules` | Create a schedule: `201` with the schedule as stored |
| `PUT` | `/home/blinds/schedules/{id}` | Replace a schedule whole, `enabled` included: `200` with the schedule |
| `POST` | `/home/blinds/schedules/{id}/enable` \| `/disable` | Switch a schedule on or off without sending the rest: `200` with the schedule |
| `DELETE` | `/home/blinds/schedules/{id}` | Remove a schedule with its targets and conditions: `204` |

- **A blind in a read** is `{"id", "name", "room", "vendor", "placement", "positioning",
  "state", "position", "lastDirection", "movedAt", "source", "reachable", "lastCommandConfirmed",
  "window", "schedulePausedSince"}`:
  - `state` is `open`, `closed`, `opening`, `closing` or `stopped`;
  - `position` is 0 (closed) to 100 (open), only from a blind that knows it;
  - `lastDirection` is `open` or `close`;
  - `movedAt` is when the state began, local time of the house;
  - `source` is who moved it (above);
  - `reachable` is whether the device answers;
  - `lastCommandConfirmed` is whether the device answered the last command of this service
    (HAS-250, above);
  - `window` is the state of its window (HAS-290): `closed`, `open`, `no sensor` or
    `unknown` (above);
  - `schedulePausedSince` - its schedules are paused since then (HAS-232).

  **A field the service does not know is left out**, never answered as closed, zero or
  unreachable: nothing before the first report, no position from an Eaton blind, no
  `reachable` right after a restart, no `lastCommandConfirmed` before a command was judged.
- **A Gen1 action** (`device` is the registry id of the blind, set in the `roller_*_url` of the
  device): `open` and `close` come when the roller **starts** that way (`opening` / `closing`),
  `stop` when it stopped - at an end or anywhere; after a stop the device is answered at once and
  its `/status` read a second later for where it is (a roller that does not answer stays `stopped`). The
  same action twice is the same state, so a repeated call is harmless. A device that is not a
  Gen1 blind of the registry gets a `404` (logged at WARN).
- **A command answers `202`**: the device (or `amx-service`) took the command — never that the
  blind got there. A single blind answers with no body.
- **`command`, `room` and `source` are taken exactly as written**; anything else is a `400`.
  `room` is the value of the registry (`living room`, `office`, …). `source` is `dashboard`
  (the default), `schedule`, `protection` or `safety` (safety-service opening the blinds of the
  room of a fire alarm, HAS-466). It becomes the `source` of the movement the command starts;
  nothing decides by it yet - no source pauses the schedules of a blind, so a schedule may move a
  blind safety opened once its window comes.
- **A room** answers `{"room", "command", "moved": [{"id", "name"}], "failed": [{"id", "name", "code"}]}`.
  A blind that fails is skipped and named in `failed`, and the others still move. When none
  moved, the room fails like a single blind: `DEVICE_FAILED` when a device failed, otherwise
  the refusal of the first blind.

Failures come in the error contract of `cholewa-commons`, with a `code` to branch on:

| Status | `code` | When |
|---|---|---|
| 400 | — | an unknown `command`, `source` or `room`, a `value` outside 0–100, a missing parameter |
| 400 | `UNSUPPORTED_POSITION` | a position for a blind without `positioning` (every Eaton actuator) |
| 404 | `NOT_FOUND_BLINDS` | no switched-on blind with the `id`, no blind in the room, a Gen1 action of a device that is no Gen1 blind |
| 409 | `PROTECTION_ACTIVE` | the wind and frost protection keeps the blind where it is (HAS-249; nothing raises it yet) |
| 502 | `DEVICE_FAILED` | the device or `amx-service` did not take the command, or did not answer in time. The answer carries no more than that; what the device said is in the ERROR log. It **may have been carried out** — read the state, do not repeat it blindly |
| 502 | `REGISTRY_UNAVAILABLE` | the device registry could not be read since the start of the pod |
| 400 | `INVALID_SCHEDULE` | a schedule that breaks a rule (below); `details` says which, in words |
| 404 | `NOT_FOUND_SCHEDULE` | no schedule with the `id` |
| 400 | — | a schedule body that cannot be read: a value the API does not have (`weekend`, `ANY`), a time that is not `HH:mm`, a fraction where a whole number belongs |

Timeouts: the Shelly devices 3 s to connect and 5 s to answer (the defaults of
`shelly-client`); `amx-service` 3 s / 10 s — it may read the registry and wait for the frame
server first.

# Schedules

A schedule moves its targets **once a window** - once a day, or once a night for a window that
runs past midnight - when **every condition holds inside its window**, on the days of its type.

| Field | Values |
|---|---|
| `name` | 3–60 characters, no space at either end |
| `enabled` | `true` / `false` — a write sets it like every other field |
| `dayType` | `workday`, `day off` (a weekend, a holiday or a day off of the household, as the calendar of `database-service` says) or `any` |
| `window.from`, `window.to` | each `{"kind": "clock", "time": "HH:mm"}`, or `{"kind": "sunrise"\|"sunset", "offsetMinutes": -180..180, "earliest": "HH:mm", "latest": "HH:mm"}` — `earliest` and `latest` optional |
| `targets` | 1–30, each `{"room": "living room"}` (every blind of the room) or `{"deviceId": 53}` (one blind of the registry), each listed once |
| `conditions` | 0–10 (an empty list for none), each `{"metric", "operator", "threshold" \| "value", "holdMinutes": 0..120}` |
| `action` | `open`, `close` or `position` with `position` 0 (closed) to 100 (open) |
| `id`, `createdAt`, `updatedAt` | the service's, in a read only; a body that sends them does not set them |

- **Conditions**: `illuminance` (lx, 0–200 000), `outside temperature` (°C, −50–60) and
  `wind gust` (m/s, 0–100) are compared `lt` or `gt` with a `threshold` of at most one decimal.
  The comparison is strict, so a threshold that can never be crossed is refused (HAS-294): `lt` at
  the least of the range (`illuminance lt 0` - the darkest dusk that can be met is `lt 1`) and
  `gt` at the most (`wind gust gt 100`), with the reason in words
  (`illuminance lt 0 is never true - the station reports 0 lx at the least`);
  `raining` and `window closed` (the window of each blind of the targets, by its own sensors -
  never the room) are compared `is` with a `value`, `true` or `false`. `holdMinutes` is how long the condition has to hold without a break
  before it counts.
- **The window**: `to` before `from` is the next day (since HAS-290 - a night such as 21:00 to
  06:00); `to` equal to `from` is refused for two clock times. Where an end is a time of the
  sun, the order is known only on the day.
- **Nothing in a body has a default**: a field left out is refused with `INVALID_SCHEDULE`, never
  read as off or zero. A field that does not belong (`position` with `close`, `offsetMinutes` on a
  clock time, a `threshold` for `raining`) is refused as well. The first broken rule is the answer.
- **A target blind is not checked against the registry**: a write does not depend on
  `database-service`, and a target of a blind removed later moves nothing.
- **A write is all or nothing**: the schedule, its targets and its conditions are written in one
  transaction — a schedule stays as it was while a write fails.

Close the living room and the office door half an hour before sunset, not before 17:00 and not
after 21:30, once it has been darker than 200 lx for ten minutes:

```json
{
  "name": "Evening close",
  "enabled": true,
  "dayType": "any",
  "window": {
    "from": {"kind": "sunset", "offsetMinutes": -30, "earliest": "17:00", "latest": "21:30"},
    "to": {"kind": "clock", "time": "23:00"}
  },
  "targets": [{"room": "living room"}, {"deviceId": 53}],
  "conditions": [{"metric": "illuminance", "operator": "lt", "threshold": 200, "holdMinutes": 10}],
  "action": "close"
}
```

Summer shading: on a workday between 11:00 and 16:00, half-close the office once it has been
warmer than 25.5 °C for half an hour and brighter than 40 000 lx for a quarter, with its window
closed:

```json
{
  "name": "Summer shading",
  "enabled": true,
  "dayType": "workday",
  "window": {"from": {"kind": "clock", "time": "11:00"}, "to": {"kind": "clock", "time": "16:00"}},
  "targets": [{"room": "office"}],
  "conditions": [
    {"metric": "outside temperature", "operator": "gt", "threshold": 25.5, "holdMinutes": 30},
    {"metric": "illuminance", "operator": "gt", "threshold": 40000, "holdMinutes": 15},
    {"metric": "window closed", "operator": "is", "value": true, "holdMinutes": 0}
  ],
  "action": "position",
  "position": 30
}
```

## The engine

**The pause of a blind** (HAS-232): a resident pauses every schedule of one blind
(`PUT /{id}/schedule-pause`). The engine does not move it; the run that would have moved it is
stored with the outcome `paused` - its window is used up as by any run - and the pause ends with
it, by itself. So a pause set in the evening keeps the blind as it is through the night window,
and the next window moves it again. Every schedule that would move the blind in the same minute
is held back too; a schedule whose window opens later is not. The reads of a blind answer
`schedulePausedSince` while it is paused. Without the pauses (a database away) nothing fires.

Every minute (the first time a minute after the start) every schedule is judged, and one that
fires moves the blinds of its targets it has not moved in this window, one after the other, with
the `source` `schedule`.

- **The day type** comes from `GET /home/calendar/days` of `database-service`, once a day. While
  the calendar cannot be read the weekday decides — Saturday and Sunday off — with a WARN, and the
  calendar is asked again after ten minutes.
- **The window** is resolved for the day: a clock time as it is; a sunrise or a sunset of the
  house, moved by its offset (but never past midnight) and then held between `earliest` and
  `latest`. `from` is in the window, `to` is not. **A window that ends before it starts runs past
  midnight** (HAS-290): its end is taken the next day (a sunrise: the next day's), and the night
  belongs to the day it opened on - its day type, and its once a night (`firedOn` is that day).
  While the night that opened yesterday lasts it is the one judged; a window whose ends are the
  same time is no window.
- **The weather** comes from `GET /home/weather/current` of `weather-service` every minute. A
  metric the answer leaves out, holds `stale`, or measured more than ten minutes ago is
  **unknown**; so is everything when `weather-service` cannot be read (one WARN, one INFO when
  it is back). The comparisons are strict: 200 is not `lt` 200.
- **`window closed` is judged for each blind** (HAS-290) by the window of that blind (above), with
  a hold of its own: an open window is no obstacle to closing, it selects another schedule. A
  blind without a sensor counts as closed; a blind whose window is `unknown` is not moved by a
  schedule that asks for it, while the others of the same schedule are. Say: one schedule closes
  when the window is closed, another sends the blind to 30 when it is open - once that one has
  fired, closing the window later in the evening lets the first one close the blind fully.
- **What is not known never holds**: a schedule that needs an unknown input does not fire; the
  others do.
- **A hold** counts from the first minute the condition was seen true, without a break. The holds
  live in memory: a restart, or a minute the engine could not judge, starts them again — a
  schedule then fires later, never earlier.
- **Once a window per blind**: every blind a schedule sent a command to is recorded with what came
  of it — `moved`, `failed` (it did not take the command, or did not answer — it may have moved
  all the same) or `unsupported` (a position for a blind without one). A recorded blind is not
  moved again in that window, after a restart either. A blind the protection holds back is not recorded
  and is tried again the next minute. When the runs of the day cannot be read, nothing fires.
- A blind named on its own and through its room is moved once; a target the registry does not
  know moves nothing.
- Every decision is logged at INFO with its reason when it changes — `Schedule 3 (Evening close):
  waiting for the conditions, window 17:17-23:00 of 2026-10-16: illuminance lt 200 for 10 min holding`;
  with a window condition the windows of the blinds and how many are ready follow.

`GET /home/blinds/schedules/{id}/today` answers what the engine makes of a schedule now, and
changes nothing (it reads the weather of the last minute):

```json
{
  "scheduleId": 3,
  "date": "2026-10-16",
  "dayType": "workday",
  "dayTypeFromCalendar": true,
  "runsToday": true,
  "window": {"from": "17:17", "to": "23:00"},
  "conditions": [
    {"metric": "illuminance", "operator": "lt", "threshold": 200, "holdMinutes": 10,
     "current": 150, "measuredAt": "2026-10-16T17:20:05", "trueSince": "2026-10-16T17:18:00", "state": "holding"}
  ],
  "targets": [
    {"deviceId": 53, "name": "Office door", "room": "office", "window": "no sensor",
     "firedAt": "2026-10-16T17:28:00", "outcome": "moved"},
    {"deviceId": 52, "name": "Office window", "room": "office", "window": "open"}
  ],
  "decision": "waiting for the conditions"
}
```

- `date` is the day the window opened on - yesterday while a night window that opened then still
  lasts; `dayType` and `runsToday` are of that day. `dayTypeFromCalendar` is `false` when the
  weekday decided. `window` is left out when the day has no such time of the sun; its
  `nextDay` is `true` when `to` is the next day, and left out otherwise.
- `state` of a condition: `met`, `holding` (true, the hold not over), `not met`, `unknown`, and
  `per blind` for `window closed`, whose state is that of each target;
  `current`, `measuredAt` and `trueSince` are left out when not known.
- `targets`: the blinds of the targets, and a blind moved today that the registry no longer
  knows (without `name` and `room`); `firedAt` and `outcome` once it was moved in this window;
  `window` - the state of its window; `windowClosed` - its `window closed` conditions together
  (`met` only when every one is, otherwise `unknown`, `not met` or `holding`), left out for a
  schedule without one.
- `decision`, the first that applies: `disabled`, `not today`, `no window today`, `fired today`,
  `before the window`, `after the window`, `no blind of its targets is known`,
  `waiting for the conditions`, `fires`.
- `404` `NOT_FOUND_SCHEDULE` for a schedule that does not exist.

# Database

- **Own database** `home-automation-blinds` on the managed PostgreSQL, reactive access via
  `r2dbc-postgresql`, migrations by Flyway from `src/main/resources/db/migration`.
- **`blinds_state`** (`V1`): one row per period of an unchanged state of a blind —
  `device_id` (the registry id), `state`, `position`, `last_direction`, `source`,
  `started_at`, `last_checked_at`. A row is inserted only when the state changes, or when a
  blind at rest reports another position. A reading that confirms the state moves
  `last_checked_at` of the latest row and fills in the position. The rows of one blind are
  written in the order of its changes.
- **The latest row of a blind is its highest id**, not its latest `started_at` (local time,
  which runs backwards on the night the clocks go back). The latest rows are read back once at
  the start, before the first report is applied. If the database cannot be read then, the
  state is rebuilt from the devices — within a minute for Gen1, five for Gen2.
- No retention yet: a row per change keeps the table small.
- **`blinds_schedule`, `blinds_schedule_target`, `blinds_schedule_condition`** (`V2`, HAS-246):
  a schedule with its window, action and position; its targets (a room by the name of its
  `RoomName` constant, or a `device_id` of the registry — another database, so no foreign key);
  its conditions (`threshold` for `lt` / `gt`, `expected` for `is`). The enums are stored by the
  names of their constants. The targets and conditions keep the order they were given (their
  ids) and go with their schedule (`ON DELETE CASCADE`). The CHECKs repeat what one row can say
  of a schedule.
- **`blinds_schedule_pause`** (`V4`, HAS-232): one row per paused blind - `device_id`,
  `paused_at`; deleted by the engine with the run it held back, or by `DELETE`. `V4` also adds
  `PAUSED` to the outcomes of the runs.
- **`blinds_schedule_run`** (`V3`, HAS-247): a blind a schedule sent a command to — `schedule_id`,
  `device_id`, `fired_on` (the local date), `fired_at`, `outcome` (`MOVED`, `FAILED`,
  `UNSUPPORTED`). `UNIQUE (schedule_id, device_id, fired_on)`: once a day, whatever the engine
  remembers. Gone with its schedule; no retention yet - a few rows a day.
- **`blinds_availability_alert`** (`V5`, HAS-250): one row per Shelly blind the household was
  told does not answer - `device_id`, `name`, `room`, `since`, `last_alert_at` (the alert or the
  last reminder); written once the broker took the message, deleted with the return.
