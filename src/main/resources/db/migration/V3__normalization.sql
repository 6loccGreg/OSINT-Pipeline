DO $$
DECLARE
  required_table text;
  required_index text;
BEGIN
  FOREACH required_table IN ARRAY ARRAY[
    'entity',
    'entity_alias',
    'place',
    'signal_entity',
    'signal_location',
    'unresolved_mention'
  ]
  LOOP
    IF to_regclass(required_table) IS NULL THEN
      RAISE EXCEPTION 'Slice 3 schema is missing required table: %', required_table;
    END IF;
  END LOOP;

  FOREACH required_index IN ARRAY ARRAY[
    'idx_entity_type_name',
    'idx_alias_lower',
    'idx_place_geom',
    'idx_place_name',
    'idx_se_signal',
    'idx_se_entity',
    'idx_sl_signal',
    'idx_sl_place',
    'idx_sl_geom',
    'idx_um_pending'
  ]
  LOOP
    IF to_regclass(required_index) IS NULL THEN
      RAISE EXCEPTION 'Slice 3 schema is missing required index: %', required_index;
    END IF;
  END LOOP;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = current_schema()
      AND table_name = 'signal_entity'
      AND column_name = 'analysis_run_id'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = current_schema()
      AND table_name = 'signal_location'
      AND column_name = 'analysis_run_id'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = current_schema()
      AND table_name = 'unresolved_mention'
      AND column_name = 'analysis_run_id'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = current_schema()
      AND table_name = 'place'
      AND column_name = 'geom'
  ) OR NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = current_schema()
      AND table_name = 'signal_location'
      AND column_name = 'geom'
  ) THEN
    RAISE EXCEPTION 'Slice 3 schema is missing analysis_run_id scoping or gazetteer geometry columns';
  END IF;
END $$;
