-- Generated from docs/business/services/vehicle-registration/data/vehicles.md by the
-- service-builder skill (step 9b). Do not hand-edit: change the spec and regenerate, which
-- rewrites this file. Part of the V1 baseline, so a changed file needs a fresh database.

CREATE TABLE data.vehicles (
  vin       varchar(17)      NOT NULL,
  make      varchar(100)     NOT NULL,
  model     varchar(100)     NOT NULL,
  year      integer          NOT NULL,
  value     double precision NOT NULL,
  fuel_type varchar(20)      NOT NULL,
  PRIMARY KEY (vin)
);

CREATE FUNCTION data.vehicles_json(v data.vehicles) RETURNS jsonb
LANGUAGE sql STABLE SET search_path = '' AS $$
  SELECT jsonb_build_object(
    'vin', v.vin,
    'make', v.make,
    'model', v.model,
    'year', v.year,
    'value', v.value,
    'fuelType', v.fuel_type,
    'ageYears', CASE WHEN v.year IS NULL THEN NULL
                     ELSE greatest(0, extract(year FROM current_date)::integer - v.year) END)
$$;

CREATE FUNCTION api.list_vehicles() RETURNS jsonb
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
  SELECT COALESCE(jsonb_agg(data.vehicles_json(v) ORDER BY v.make, v.vin), '[]'::jsonb)
  FROM (SELECT * FROM data.vehicles ORDER BY make, vin LIMIT 1000) v
$$;

CREATE FUNCTION api.lookup_vehicles(vin text) RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  hit data.vehicles;
BEGIN
  SELECT * INTO hit FROM data.vehicles v WHERE v.vin = lookup_vehicles.vin;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN data.vehicles_json(hit);
END
$$;

COMMENT ON FUNCTION api.list_vehicles() IS
$$List vehicles
Every vehicle, ordered by make, at most 1000: vin, make, model, year, value, fuelType, ageYears.$$;

COMMENT ON FUNCTION api.lookup_vehicles(text) IS
$$Look up one vehicle by vin
Returns vin, make, model, year, value, fuelType, ageYears. 404 not_found when no vehicle has the vin.$$;

REVOKE EXECUTE ON FUNCTION
    data.vehicles_json(data.vehicles),
    api.list_vehicles(),
    api.lookup_vehicles(text)
  FROM PUBLIC;
GRANT EXECUTE ON FUNCTION api.list_vehicles() TO registry_anon, registry_engine;
GRANT EXECUTE ON FUNCTION api.lookup_vehicles(text) TO registry_engine;

INSERT INTO data.vehicles (vin, make, model, year, value, fuel_type) VALUES
  ('WVWZZZ1KZAW123001', 'VW', 'Golf 1.4 TSI', 2018, 8400, 'Petrol'),
  ('TMBJC23456789012X', 'Skoda', 'Octavia 1.5 TSI', 2020, 14500, 'Petrol'),
  ('5YJ3E1EA1JF000123', 'Tesla', 'Model 3 Long Range', 2022, 38000, 'Electric'),
  ('YV1UZA8VCK1234001', 'Volvo', 'XC60 2.0 D4', 2019, 22000, 'Diesel'),
  ('WBA5R7C50KAA00789', 'BMW', 'X3 xDrive20d', 2021, 34000, 'Diesel'),
  ('WAUZZZ8K6HA001234', 'Audi', 'A4 2.0 TDI', 2017, 15500, 'Diesel'),
  ('JTNK4RBE60J123456', 'Toyota', 'Corolla 1.8 Hybrid', 2023, 19800, 'Hybrid'),
  ('VF15RBA0H55012345', 'Renault', 'Clio 1.2', 2015, 4200, 'Petrol'),
  ('WDD2130421A123456', 'Mercedes-Benz', 'E 220d', 2020, 42500, 'Diesel'),
  ('WP0AB2A91KS123456', 'Porsche', '911 Carrera', 2019, 88000, 'Petrol');
