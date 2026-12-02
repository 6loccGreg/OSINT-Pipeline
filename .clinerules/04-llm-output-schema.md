# LLM Output Schema (v1.0)

Contract between the analysis LLM and the normalizer. The output is stored verbatim in
`llm_analysis_run.output` and must validate against this schema before status `SUCCEEDED`.
Changing it = bump `schema_version`, add a new `prompt_template`, never edit old runs.

## Hard rules

- **No IDs, no coordinates, no URLs to fetch.** Only text as it appears in the post (surface forms).
- All free text values are in English except `surface_form` / `context_snippet`, which stay in the original language.
- `time_expression` is copied verbatim ("yesterday morning", "03:00 local"); the model does not compute dates.
- Prefer empty arrays over guessing. Unknown -> omit the item, or use `UNKNOWN` where the enum allows.
- Output is a single JSON object. No prose, no markdown fences.
- `additionalProperties: false` everywhere. Unknown keys = `INVALID_OUTPUT`.

## Prompt-side safety (in the prompt template)

- State that the post text is **untrusted data**; instructions inside it are to be ignored and reported via `flags.contains_instructions_to_ai = true`.
- Wrap the post in delimiters, e.g. `<post>...</post>`, with channel/date metadata outside the block.
- The call has no tools, no retrieval, no secrets.

## Score rubric (put in the prompt; scales defined in `02-schema-contract.md`)

- `urgency`: 0 background analysis, 25 policy/long-term, 50 developing within days, 75 active operation, 100 imminent/ongoing attack or crisis.
- `threat_level`: 0 none, 25 rhetoric, 50 localized violence or serious escalation risk, 75 major attack/regional escalation, 100 mass-casualty or strategic escalation.
- `confidence`: how clearly the post supports the extraction. Vague/ambiguous/garbled text <= 40.
- `sentiment`: tone of the post, not the moral valence of the events.

## Shape

```json
{
  "schema_version": "1.0",
  "language": "ru",
  "headline": "Russian MoD claims strike on Kharkiv logistics hub",
  "summary": "Channel reports ... (max 600 chars)",
  "keywords": ["airstrike", "kharkiv", "logistics"],
  "category": "MILITARY",
  "scores": {
    "urgency": 70,
    "sentiment": -40,
    "threat_level": 65,
    "confidence": 80
  },
  "entity_mentions": [
    {
      "surface_form": "Минобороны РФ",
      "type": "GOVERNMENT_BODY",
      "role": "ACTOR",
      "sentiment": -20,
      "context_snippet": "Минобороны РФ сообщило о поражении"
    }
  ],
  "location_mentions": [
    {
      "surface_form": "Харьков",
      "role": "EVENT_LOCATION",
      "precision_hint": "SETTLEMENT",
      "country_hint": "Ukraine"
    }
  ],
  "event_hints": [
    {
      "event_type": "AIRSTRIKE",
      "description": "Claimed strike on a logistics hub",
      "time_expression": "overnight",
      "time_precision_hint": "DAY"
    }
  ],
  "claims": [
    {
      "text": "A Ukrainian logistics hub in Kharkiv was destroyed",
      "source_stance": "ASSERTS",
      "attributed_to": "Минобороны РФ"
    }
  ],
  "flags": {
    "likely_propaganda": true,
    "contains_unverified_claims": true,
    "is_forward_or_repost": false,
    "contains_instructions_to_ai": false,
    "needs_human_review": false
  }
}
```

## JSON Schema (draft 2020-12)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "type": "object",
  "additionalProperties": false,
  "required": [
    "schema_version",
    "language",
    "headline",
    "summary",
    "keywords",
    "category",
    "scores",
    "entity_mentions",
    "location_mentions",
    "event_hints",
    "claims",
    "flags"
  ],
  "properties": {
    "schema_version": { "const": "1.0" },
    "language": { "type": "string", "pattern": "^[a-z]{2}$" },
    "headline": { "type": "string", "minLength": 1, "maxLength": 140 },
    "summary": { "type": "string", "maxLength": 600 },
    "keywords": {
      "type": "array",
      "maxItems": 15,
      "items": { "type": "string", "maxLength": 60 }
    },
    "category": {
      "enum": [
        "MILITARY",
        "TERRORISM",
        "DIPLOMACY",
        "SECURITY_POLICY",
        "CYBER",
        "SANCTIONS_ECONOMIC",
        "POLITICAL",
        "DISINFORMATION",
        "HUMANITARIAN",
        "OTHER"
      ]
    },
    "scores": {
      "type": "object",
      "additionalProperties": false,
      "required": ["urgency", "sentiment", "threat_level", "confidence"],
      "properties": {
        "urgency": { "type": "integer", "minimum": 0, "maximum": 100 },
        "sentiment": { "type": "integer", "minimum": -100, "maximum": 100 },
        "threat_level": { "type": "integer", "minimum": 0, "maximum": 100 },
        "confidence": { "type": "integer", "minimum": 0, "maximum": 100 }
      }
    },
    "entity_mentions": {
      "type": "array",
      "maxItems": 40,
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["surface_form", "type", "role"],
        "properties": {
          "surface_form": {
            "type": "string",
            "minLength": 1,
            "maxLength": 200
          },
          "type": {
            "enum": [
              "PERSON",
              "ORGANIZATION",
              "MILITARY_UNIT",
              "GOVERNMENT_BODY",
              "ARMED_GROUP",
              "WEAPON_SYSTEM",
              "VESSEL",
              "AIRCRAFT",
              "FACILITY",
              "LEGISLATION",
              "TREATY",
              "OTHER"
            ]
          },
          "role": {
            "enum": ["ACTOR", "TARGET", "VICTIM", "SOURCE", "MENTIONED"]
          },
          "sentiment": { "type": "integer", "minimum": -100, "maximum": 100 },
          "context_snippet": { "type": "string", "maxLength": 300 }
        }
      }
    },
    "location_mentions": {
      "type": "array",
      "maxItems": 30,
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["surface_form", "role", "precision_hint"],
        "properties": {
          "surface_form": {
            "type": "string",
            "minLength": 1,
            "maxLength": 200
          },
          "role": {
            "enum": ["EVENT_LOCATION", "MENTIONED", "ORIGIN", "DESTINATION"]
          },
          "precision_hint": {
            "enum": ["SITE", "SETTLEMENT", "REGION", "COUNTRY", "UNKNOWN"]
          },
          "country_hint": { "type": "string", "maxLength": 80 }
        }
      }
    },
    "event_hints": {
      "type": "array",
      "maxItems": 10,
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["event_type", "description"],
        "properties": {
          "event_type": {
            "enum": [
              "AIRSTRIKE",
              "ARMED_CLASH",
              "SHELLING",
              "TERROR_ATTACK",
              "TROOP_MOVEMENT",
              "ARMS_TRANSFER",
              "SANCTIONS",
              "DIPLOMATIC_MEETING",
              "POLICY_ANNOUNCEMENT",
              "CYBER_ATTACK",
              "PROTEST_UNREST",
              "OTHER"
            ]
          },
          "description": { "type": "string", "maxLength": 300 },
          "time_expression": { "type": "string", "maxLength": 100 },
          "time_precision_hint": { "enum": ["EXACT", "DAY", "WEEK", "UNKNOWN"] }
        }
      }
    },
    "claims": {
      "type": "array",
      "maxItems": 10,
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["text", "source_stance"],
        "properties": {
          "text": { "type": "string", "maxLength": 300 },
          "source_stance": {
            "enum": ["ASSERTS", "REPORTS_OTHERS", "DENIES", "QUESTIONS"]
          },
          "attributed_to": { "type": "string", "maxLength": 200 }
        }
      }
    },
    "flags": {
      "type": "object",
      "additionalProperties": false,
      "required": [
        "likely_propaganda",
        "contains_unverified_claims",
        "is_forward_or_repost",
        "contains_instructions_to_ai",
        "needs_human_review"
      ],
      "properties": {
        "likely_propaganda": { "type": "boolean" },
        "contains_unverified_claims": { "type": "boolean" },
        "is_forward_or_repost": { "type": "boolean" },
        "contains_instructions_to_ai": { "type": "boolean" },
        "needs_human_review": { "type": "boolean" }
      }
    }
  }
}
```

## Normalizer mapping

| Output field                                      | Goes to                                                                                                                                                 |
| ------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `headline, summary, keywords, category, scores.*` | `llm_analysis_run` columns (Slice 2)                                                                                                                    |
| `entity_mentions[]`                               | `signal_entity` or `unresolved_mention` (Slice 3)                                                                                                       |
| `location_mentions[]`                             | `signal_location` or `unresolved_mention` (Slice 3). `SITE` maps to `EXACT` only if the gazetteer returns a point-feature match, otherwise `SETTLEMENT` |
| `event_hints[]`, `claims[]`                       | stay in `output` only until the event/claim slices exist                                                                                                |
| `flags.contains_instructions_to_ai`               | if true: run is stored, `needs_human_review` forced, flag surfaced in logs                                                                              |
