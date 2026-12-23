package com.ev.charging.services.station.service;

import com.ev.charging.services.model.Station;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationSearchItemDto;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GlobalOverpassEvServiceTest {

    private MockRestServiceServer mockServer;
    private OsmStationDetailStore detailStore;
    private GlobalOverpassEvService service;

    @BeforeEach
    void setUp() {
        StationGeoSearchService stubGeoSearch = new StationGeoSearchService(null, null, null, null, null) {
            @Override
            public StationSearchPageDto search(
                    double lat,
                    double lng,
                    double radiusKm,
                    Station.ConnectorType connector,
                    Integer minPowerKw,
                    Double minPrice,
                    Double maxPrice,
                    int page,
                    int size) {
                return new StationSearchPageDto(List.of(), 0, 50, 0, 0, false, List.of("tek9"));
            }
        };

        StringRedisTemplate noOpRedis = new StringRedisTemplate();
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        detailStore = new OsmStationDetailStore(noOpRedis, mapper);

        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        service = new GlobalOverpassEvService(
                stubGeoSearch,
                detailStore,
                noOpRedis,
                mapper,
                builder.build(),
                true,
                "https://overpass-api.de/api/interpreter",
                "https://overpass.kumi.systems/api/interpreter",
                600);
    }

    @Test
    void queriesOverpassNwrParsesNodeAndWayCenterAndCachesResult() {
        String osmPayload = """
                {
                  "version": 0.6,
                  "elements": [
                    {
                      "type": "node",
                      "id": 987654321,
                      "lat": 18.5204,
                      "lon": 73.8567,
                      "tags": {
                        "amenity": "charging_station",
                        "name": "Shivajinagar Rapid Hub",
                        "operator": "Tata Power",
                        "addr:street": "JM Road",
                        "addr:city": "Pune",
                        "socket:type2_combo": "2",
                        "socket:type2_combo:output": "120 kW",
                        "socket:type2": "2",
                        "socket:type2:output": "22 kW"
                      }
                    },
                    {
                      "type": "way",
                      "id": 11223344,
                      "center": { "lat": 18.5250, "lon": 73.8600 },
                      "tags": {
                        "amenity": "charging_station",
                        "name": "Koregaon Plaza Charger",
                        "operator": "Jio-bp pulse",
                        "access": "customers",
                        "maxpower": "60 kW",
                        "socket:type2_combo": "1"
                      }
                    },
                    {
                      "type": "node",
                      "id": 999888777,
                      "lat": 18.5220,
                      "lon": 73.8580,
                      "tags": {
                        "amenity": "restaurant",
                        "name": "Should Not Appear Cafe"
                      }
                    }
                  ]
                }
                """;

        mockServer.expect(requestTo("https://overpass-api.de/api/interpreter"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(Matchers.containsString("nwr")))
                .andExpect(content().string(Matchers.containsString("out+center+60")))
                .andExpect(content().string(Matchers.containsString("around%3A10000")))
                .andRespond(withSuccess(osmPayload, MediaType.APPLICATION_JSON));

        StationSearchPageDto page = service.searchNearby(
                18.5204, 73.8567, 25.0, null, null, null, null, 0, 30);

        assertThat(page.items()).hasSize(2);
        StationSearchItemDto item = page.items().getFirst();
        assertThat(item.id()).isEqualTo(-987654321L);
        assertThat(item.name()).isEqualTo("Shivajinagar Rapid Hub");
        assertThat(item.address()).isEqualTo("JM Road, Pune");
        assertThat(item.operatorName()).isEqualTo("Tata Power");
        assertThat(item.accessType()).isEqualTo("public");
        assertThat(item.status()).isEqualTo(Station.ConnectorStatus.AVAILABLE);
        assertThat(item.connectors()).anyMatch(c -> "CCS2".equals(c.connectorType()) && c.maxPowerKw() == 120);
        assertThat(item.connectors()).anyMatch(c -> "TYPE_2".equals(c.connectorType()) && c.maxPowerKw() == 22);

        StationSearchItemDto second = page.items().get(1);
        assertThat(second.id()).isEqualTo(-11223344L);
        assertThat(second.name()).isEqualTo("Koregaon Plaza Charger");
        assertThat(second.address()).doesNotContain("OpenStreetMap Hub");
        assertThat(second.accessType()).isEqualTo("customers");
        assertThat(second.connectors()).anyMatch(c -> "CCS2".equals(c.connectorType()) && c.maxPowerKw() == 60);
        assertThat(page.items()).noneMatch(s -> s.name().contains("Cafe"));

        Optional<StationDetailDto> cachedDetail = detailStore.get(-987654321L);
        assertThat(cachedDetail).isPresent();
        assertThat(cachedDetail.get().chargers()).hasSize(4);

        // Second nearby call hits L1 cache without a second Overpass HTTP request
        StationSearchPageDto cachedPage = service.searchNearby(
                18.5205, 73.8568, 25.0, "CCS2", 100, null, null, 0, 30);
        assertThat(cachedPage.items()).hasSize(1);
        mockServer.verify();
    }

    @Test
    void fallsBackToKumiMirrorWhenPrimaryOverpassFails() {
        String mirrorPayload = """
                {
                  "version": 0.6,
                  "elements": [
                    {
                      "type": "node",
                      "id": 44556677,
                      "lat": 18.5210,
                      "lon": 73.8570,
                      "tags": {
                        "amenity": "charging_station",
                        "name": "Mirror Verified Hub",
                        "socket:type2": "2"
                      }
                    }
                  ]
                }
                """;

        mockServer.expect(requestTo("https://overpass-api.de/api/interpreter"))
                .andRespond(withServerError());
        mockServer.expect(requestTo("https://overpass.kumi.systems/api/interpreter"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(mirrorPayload, MediaType.APPLICATION_JSON));

        StationSearchPageDto page = service.searchNearby(
                18.5204, 73.8567, 10.0, null, null, null, null, 0, 30);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().name()).isEqualTo("Mirror Verified Hub");
        mockServer.verify();
    }

    @Test
    void returnsLocalStationsGracefullyWhenBothOverpassMirrorsFail() {
        mockServer.expect(requestTo("https://overpass-api.de/api/interpreter"))
                .andRespond(withServerError());
        mockServer.expect(requestTo("https://overpass.kumi.systems/api/interpreter"))
                .andRespond(withServerError());

        StationSearchPageDto page = service.searchNearby(
                18.5204, 73.8567, 10.0, null, null, null, null, 0, 30);
        assertThat(page.items()).isEmpty();
        mockServer.verify();
    }

    @Test
    void mergesOpenChargeMapAndOverpassDeduplicatesWithin50mAndReverseGeocodesUnnamedNode() {
        StationGeoSearchService emptyGeo = new StationGeoSearchService(null, null, null, null, null) {
            @Override
            public StationSearchPageDto search(
                    double lat,
                    double lng,
                    double radiusKm,
                    Station.ConnectorType connector,
                    Integer minPowerKw,
                    Double minPrice,
                    Double maxPrice,
                    int page,
                    int size) {
                return new StationSearchPageDto(List.of(), 0, 50, 0, 0, false, List.of("tek9"));
            }
        };
        StringRedisTemplate noOpRedis = new StringRedisTemplate();
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer ocmMock = MockRestServiceServer.bindTo(builder).build();

        GlobalOverpassEvService combinedService = new GlobalOverpassEvService(
                emptyGeo,
                detailStore,
                noOpRedis,
                mapper,
                builder.build(),
                true,
                "https://overpass-api.de/api/interpreter",
                "https://overpass.kumi.systems/api/interpreter",
                "test-ocm-key",
                "https://api.openchargemap.io/v3/poi/",
                "https://nominatim.openstreetmap.org/reverse",
                true,
                600);

        String ocmJson = """
                [
                  {
                    "ID": 291845,
                    "AddressInfo": {
                      "Title": "Phoenix Marketcity Fast Hub",
                      "AddressLine1": "Viman Nagar Rd",
                      "Town": "Pune",
                      "Postcode": "411014",
                      "Latitude": 18.5621,
                      "Longitude": 73.9167
                    },
                    "OperatorInfo": { "Title": "Tata Power EZ Charge" },
                    "UsageType": { "Title": "Public" },
                    "StatusType": { "ID": 50, "IsOperational": true },
                    "Connections": [
                      {
                        "ConnectionTypeID": 33,
                        "ConnectionType": { "ID": 33, "Title": "CCS (Type 2)" },
                        "PowerKW": 60,
                        "Quantity": 2
                      }
                    ]
                  }
                ]
                """;

        String overpassJson = """
                {
                  "version": 0.6,
                  "elements": [
                    {
                      "type": "node",
                      "id": 77112233,
                      "lat": 18.5622,
                      "lon": 73.9168,
                      "tags": {
                        "amenity": "charging_station",
                        "name": "Duplicate OSM Pin Within 50m",
                        "socket:type2_combo": "1"
                      }
                    },
                    {
                      "type": "node",
                      "id": 88445566,
                      "lat": 18.5284,
                      "lon": 73.8415,
                      "tags": {
                        "amenity": "charging_station",
                        "name": "FC Road Charger",
                        "socket:type2": "2"
                      }
                    }
                  ]
                }
                """;

        String nominatimJson = """
                {
                  "display_name": "Fergusson College Road, Deccan Gymkhana, Pune, 411004, India",
                  "address": {
                    "road": "FC Road",
                    "suburb": "Deccan Gymkhana",
                    "city": "Pune",
                    "postcode": "411004"
                  }
                }
                """;

        ocmMock.expect(requestTo(Matchers.allOf(
                        Matchers.startsWith("https://api.openchargemap.io/v3/poi/"),
                        Matchers.containsString("distance=10"),
                        Matchers.containsString("maxresults=40"))))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-API-Key", "test-ocm-key"))
                .andRespond(withSuccess(ocmJson, MediaType.APPLICATION_JSON));

        ocmMock.expect(requestTo("https://overpass-api.de/api/interpreter"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(overpassJson, MediaType.APPLICATION_JSON));

        ocmMock.expect(requestTo(Matchers.startsWith("https://nominatim.openstreetmap.org/reverse")))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(nominatimJson, MediaType.APPLICATION_JSON));

        StationSearchPageDto page = combinedService.searchNearby(
                18.5284, 73.8415, 10.0, null, null, null, null, 0, 30);

        assertThat(page.items()).hasSize(2);
        assertThat(page.items()).noneMatch(s -> s.name().contains("Duplicate OSM Pin"));

        StationSearchItemDto osmItem = page.items().stream()
                .filter(s -> "OSM-88445566".equals(s.externalId()))
                .findFirst()
                .orElseThrow();
        assertThat(osmItem.address()).isEqualTo("FC Road, Deccan Gymkhana, Pune, 411004");
        assertThat(osmItem.address()).doesNotContain("OpenStreetMap Hub");

        StationSearchItemDto ocmItem = page.items().stream()
                .filter(s -> "OCM-291845".equals(s.externalId()))
                .findFirst()
                .orElseThrow();
        assertThat(ocmItem.name()).isEqualTo("Phoenix Marketcity Fast Hub");
        assertThat(ocmItem.address()).isEqualTo("Viman Nagar Rd, Pune, 411014");
        assertThat(ocmItem.operatorName()).isEqualTo("Tata Power EZ Charge");
        assertThat(ocmItem.connectors()).anyMatch(c -> "CCS2".equals(c.connectorType()) && c.maxPowerKw() == 60);
        assertThat(detailStore.get(-1_000_000_291_845L)).isPresent();
        ocmMock.verify();
    }

    @Test
    void loadsVerifiedIndiaStationsDeduplicatesWithin50mAndSupportsMappls() {
        StationGeoSearchService emptyGeo = new StationGeoSearchService(null, null, null, null, null) {
            @Override
            public StationSearchPageDto search(
                    double lat,
                    double lng,
                    double radiusKm,
                    Station.ConnectorType connector,
                    Integer minPowerKw,
                    Double minPrice,
                    Double maxPrice,
                    int page,
                    int size) {
                return new StationSearchPageDto(List.of(), 0, 50, 0, 0, false, List.of("tek9"));
            }
        };
        StringRedisTemplate noOpRedis = new StringRedisTemplate();
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mapplsMock = MockRestServiceServer.bindTo(builder).build();

        GlobalOverpassEvService indiaService = new GlobalOverpassEvService(
                emptyGeo,
                detailStore,
                noOpRedis,
                mapper,
                builder.build(),
                true,
                "https://overpass-api.de/api/interpreter",
                "https://overpass.kumi.systems/api/interpreter",
                "",
                "https://api.openchargemap.io/v3/poi/",
                "https://nominatim.openstreetmap.org/reverse",
                false,
                true,
                "mappls-id",
                "mappls-secret",
                "https://outpost.mapmyindia.com/api/security/oauth/token",
                "https://atlas.mappls.com/api/places/nearby/json",
                600);

        mapplsMock.expect(requestTo("https://outpost.mapmyindia.com/api/security/oauth/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"mappls-tok-1\"}", MediaType.APPLICATION_JSON));

        String mapplsJson = """
                {
                  "suggestedLocations": [
                    {
                      "eLoc": "ELOC99",
                      "placeName": "Mappls Baner EV Plaza",
                      "placeAddress": "Baner Rd, Pune 411045",
                      "latitude": 18.5645,
                      "longitude": 73.7768
                    }
                  ]
                }
                """;
        mapplsMock.expect(requestTo(Matchers.startsWith("https://atlas.mappls.com/api/places/nearby/json")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer mappls-tok-1"))
                .andRespond(withSuccess(mapplsJson, MediaType.APPLICATION_JSON));

        String duplicateOverpass = """
                {
                  "version": 0.6,
                  "elements": [
                    {
                      "type": "node",
                      "id": 33445566,
                      "lat": 18.47755,
                      "lon": 73.86155,
                      "tags": {
                        "amenity": "charging_station",
                        "name": "Duplicate Bijlify OSM Node",
                        "addr:street": "Chaitraban Rd",
                        "socket:type2_combo": "1"
                      }
                    }
                  ]
                }
                """;
        mapplsMock.expect(requestTo("https://overpass-api.de/api/interpreter"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(duplicateOverpass, MediaType.APPLICATION_JSON));

        StationSearchPageDto page = indiaService.searchNearby(
                18.4775, 73.8615, 25.0, null, null, null, null, 0, 40);

        assertThat(page.items()).hasSize(24);
        assertThat(page.items()).anyMatch(s -> s.name().contains("Karve Nagar"));
        assertThat(page.items()).anyMatch(s -> s.name().contains("Balgandharva"));
        assertThat(page.items()).anyMatch(s -> s.name().contains("Tathawade"));
        assertThat(page.items()).anyMatch(s -> "Bijlify Charging Station".equals(s.name())
                && s.address().contains("Bibwewadi"));
        assertThat(page.items()).anyMatch(s -> "Samkuev Charging Station".equals(s.name())
                && s.connectors().stream().anyMatch(c -> "BHARAT_AC001".equals(c.connectorType())));
        assertThat(page.items()).anyMatch(s -> "Mappls Baner EV Plaza".equals(s.name()));
        assertThat(page.items()).noneMatch(s -> "Duplicate Bijlify OSM Node".equals(s.name()));
        assertThat(detailStore.get(-2_000_000_000_001L)).isPresent();
        mapplsMock.verify();
    }
}
