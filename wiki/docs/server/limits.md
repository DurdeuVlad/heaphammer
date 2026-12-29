---
title: Limits
description: How large a test may be, and when it has to stop itself. The file config/heaphammer.json.
keywords: [config, heaphammer.json, settings, maxRadius, maxBatchSize, ceiling, circuit breaker, limit, configuration]
---

A run that asks for more is refused before it starts:

{{ chat("/hh run chunks --batch=500", "Invalid parameter: Batch size 500 exceeds configured safety ceiling (128). To allow larger batch sizes, increase 'maxBatchSize' in config/heaphammer.json and run '/hh config reload'.") }}

## Change one

1. Open `config/heaphammer.json` in the server folder. It is there after the first start.
2. Change the number and save.
3. Type `/hh config reload`.

`/hh config show` lists what counts right now.

## All of them

{{ limits() }}
