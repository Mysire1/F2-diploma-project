ALTER TABLE assessments
    ADD COLUMN adverse_weather_probability_bp int CHECK (adverse_weather_probability_bp BETWEEN 0 AND 10000),
    ADD COLUMN mined_area_share_bp            int CHECK (mined_area_share_bp BETWEEN 0 AND 10000),
    ADD COLUMN distance_to_combat_zone_km     int CHECK (distance_to_combat_zone_km >= 0);
