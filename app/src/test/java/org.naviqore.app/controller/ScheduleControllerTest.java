package org.naviqore.app.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.naviqore.app.dto.*;
import org.naviqore.app.exception.InvalidCoordinatesException;
import org.naviqore.app.exception.InvalidParametersException;
import org.naviqore.app.exception.StopNotFoundException;
import org.naviqore.service.ScheduleInformationService;
import org.naviqore.service.Validity;
import org.naviqore.utils.spatial.GeoCoordinate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.naviqore.app.dto.DtoMapper.map;

@ExtendWith(MockitoExtension.class)
public class ScheduleControllerTest {

    @Mock
    private ScheduleInformationService scheduleInformationService;

    @InjectMocks
    private ScheduleController scheduleController;

    @Nested
    class ScheduleInfo {
        static Stream<Arguments> provideScheduleInfoTestCombinations() {
            boolean[] hasWheelchairAccessible = {true, false};
            boolean[] hasBikeAllowed = {true, false};
            boolean[] hasTravelModes = {true, false};

            // create all permutations based on the boolean arrays (not hard coded)
            Stream<Arguments> stream = Stream.of();
            for (boolean hasWheelchairAccessibleValue : hasWheelchairAccessible) {
                for (boolean hasBikeAllowedValue : hasBikeAllowed) {
                    for (boolean hasTravelModesValue : hasTravelModes) {
                        stream = Stream.concat(stream, Stream.of(
                                Arguments.of(hasWheelchairAccessibleValue, hasBikeAllowedValue, hasTravelModesValue)));
                    }
                }
            }
            return stream;
        }

        @ParameterizedTest(name = "scheduleInfo_{index}")
        @MethodSource("provideScheduleInfoTestCombinations")
        void testQueryConfigValues(boolean hasWheelchairAccessible, boolean hasBikeAllowed, boolean hasTravelModes) {
            FakePublicTransitService fakeService = new FakePublicTransitService();
            fakeService.setHasWheelchairAccessible(hasWheelchairAccessible);
            fakeService.setHasBikeAllowed(hasBikeAllowed);
            fakeService.setHasTravelModes(hasTravelModes);

            LocalDate expStartDate = fakeService.getValidity().getStartDate();
            LocalDate expEndDate = fakeService.getValidity().getEndDate();

            ScheduleController scheduleController = new ScheduleController(fakeService);

            org.naviqore.app.dto.ScheduleInfo scheduleInfo = scheduleController.getScheduleInfo();
            assertEquals(hasWheelchairAccessible, scheduleInfo.isHasWheelchairAccessible());
            assertEquals(hasBikeAllowed, scheduleInfo.isHasBikeAllowed());
            assertEquals(hasTravelModes, scheduleInfo.isHasTravelModes());
            assertEquals(hasTravelModes, !scheduleInfo.getTravelModes().isEmpty());
            assertEquals(expStartDate, scheduleInfo.getScheduleValidity().getStartDate());
            assertEquals(expEndDate, scheduleInfo.getScheduleValidity().getEndDate());
        }

        @Test
        void shouldListTheTravelModes() {
            FakePublicTransitService fakeService = new FakePublicTransitService();
            fakeService.setHasTravelModes(true);

            List<TravelMode> travelModes = new ScheduleController(fakeService).getScheduleInfo().getTravelModes();

            assertEquals(List.of("BUS", "TRAM"), travelModes.stream().map(TravelMode::getId).toList());
            assertEquals(List.of("Bus", "Tram"), travelModes.stream().map(TravelMode::getName).toList());
            assertEquals(List.of(TravelModeCategory.BUS, TravelModeCategory.TRAM),
                    travelModes.stream().map(TravelMode::getCategory).toList());
        }

        @Test
        void shouldGiveTheStateOfTheData() {
            FakePublicTransitService fakeService = new FakePublicTransitService();
            Instant loadedAt = Instant.parse("2026-12-14T03:00:00Z");
            Instant realtimeUpdatedAt = Instant.parse("2026-12-14T10:05:00Z");
            fakeService.setScheduleVersion("2026-12-14");
            fakeService.setScheduleLoadedAt(loadedAt);
            fakeService.setRealtimeUpdatedAt(realtimeUpdatedAt);

            org.naviqore.app.dto.ScheduleInfo scheduleInfo = new ScheduleController(fakeService).getScheduleInfo();

            assertEquals("2026-12-14", scheduleInfo.getScheduleVersion());
            assertEquals(loadedAt.atOffset(ZoneOffset.UTC), scheduleInfo.getScheduleLoadedAt());
            assertEquals(realtimeUpdatedAt.atOffset(ZoneOffset.UTC), scheduleInfo.getRealtimeUpdatedAt());
        }

        @Test
        void shouldLeaveOutTheStateTheServiceDoesNotTell() {
            FakePublicTransitService fakeService = new FakePublicTransitService();
            fakeService.setScheduleLoadedAt(null);

            org.naviqore.app.dto.ScheduleInfo scheduleInfo = new ScheduleController(fakeService).getScheduleInfo();

            assertNull(scheduleInfo.getScheduleVersion());
            assertNull(scheduleInfo.getScheduleLoadedAt());
            assertNull(scheduleInfo.getRealtimeUpdatedAt());
        }
    }

    @Nested
    class AutoCompleteStops {

        @Test
        void shouldSucceedWithValidQuery() {
            String query = "query";
            when(scheduleInformationService.getStops(query, map(SearchType.STARTS_WITH),
                    map(StopSortStrategy.ALPHABETICAL))).thenReturn(List.of());
            List<Stop> stops = scheduleController.getAutoCompleteStops(query, SearchType.STARTS_WITH,
                    StopSortStrategy.ALPHABETICAL, 10);

            assertNotNull(stops);
        }

    }

    @Nested
    class GetNearestStops {

        @Test
        void shouldSucceedWithValidQuery() {
            GeoCoordinate location = new GeoCoordinate(0, 0);
            int radius = 1000;
            int limit = 10;

            when(scheduleInformationService.getNearestStops(location, radius)).thenReturn(List.of());

            List<DistanceToStop> stops = scheduleController.getNearestStops(location.latitude(), location.longitude(),
                    radius, limit);

            assertNotNull(stops);
        }

        @ParameterizedTest(name = "Test case {index}: Latitude={0}, Longitude={1}")
        @CsvSource({"91, 0", "-91, 0", "0, 181", "0, -181", "91, 181", "-91, -181"})
        void shouldFailWithInvalidCoordinates(double latitude, double longitude) {
            InvalidCoordinatesException exception = assertThrows(InvalidCoordinatesException.class,
                    () -> scheduleController.getNearestStops(latitude, longitude, 1000, 10));
            assertNotNull(exception.getMessage());
        }
    }

    @Nested
    class GetRandomStop {

        @Test
        void shouldReturnStopMappedFromService() {
            GeoCoordinate coordinate = new GeoCoordinate(47.3769, 8.5417);
            org.naviqore.service.Stop serviceStop = mock(org.naviqore.service.Stop.class);
            when(serviceStop.getId()).thenReturn("stopId");
            when(serviceStop.getName()).thenReturn("Zurich HB");
            when(serviceStop.getCoordinate()).thenReturn(coordinate);
            when(scheduleInformationService.getRandomStop()).thenReturn(serviceStop);

            Stop stop = scheduleController.getRandomStop();

            assertEquals("stopId", stop.getId());
            assertEquals("Zurich HB", stop.getName());
            assertEquals(coordinate, stop.getCoordinates());
            verify(scheduleInformationService).getRandomStop();
        }

    }

    @Nested
    class GetStop {

        @Test
        void shouldSucceedWithValidQuery() throws org.naviqore.service.exception.StopNotFoundException {
            String stopId = "stopId";
            org.naviqore.service.Stop serviceStop = mock(org.naviqore.service.Stop.class);
            when(scheduleInformationService.getStopById(stopId)).thenReturn(serviceStop);
            Stop stop = scheduleController.getStop(stopId);
            assertNotNull(stop);
        }

        @Test
        void shouldFailWithStopNotFoundException() throws org.naviqore.service.exception.StopNotFoundException {
            String stopId = "stopId";
            when(scheduleInformationService.getStopById(stopId)).thenThrow(
                    org.naviqore.service.exception.StopNotFoundException.class);
            StopNotFoundException exception = assertThrows(StopNotFoundException.class,
                    () -> scheduleController.getStop(stopId));
            assertEquals("Stop with ID 'stopId' not found.", exception.getMessage());
            assertEquals("stopId", exception.getStopId());
        }

    }

    @Nested
    class GetStopTimes {

        @Mock
        private Validity validity;

        @BeforeEach
        void setUp() {
            when(scheduleInformationService.getValidity()).thenReturn(validity);
            when(validity.isWithin(any(OffsetDateTime.class))).thenReturn(true);
        }

        @Test
        void shouldSucceedWithNullUntilDateTime() throws org.naviqore.service.exception.StopNotFoundException {
            String stopId = "stopId";
            int limit = 10;
            OffsetDateTime fromTime = OffsetDateTime.now();
            OffsetDateTime expectedUntil = fromTime.plusHours(6);

            org.naviqore.service.Stop serviceStop = mock(org.naviqore.service.Stop.class);
            when(scheduleInformationService.getStopById(stopId)).thenReturn(serviceStop);
            when(scheduleInformationService.getStopTimes(any(), any(), any(), any(), any(), any())).thenReturn(
                    List.of());

            List<StopEvent> result = scheduleController.getStopTimes(stopId, fromTime, null, TimeType.DEPARTURE,
                    StopScope.CHILDREN, RealtimeMode.REALTIME, limit);

            assertNotNull(result);
            verify(scheduleInformationService).getStopTimes(eq(serviceStop), eq(fromTime), eq(expectedUntil),
                    eq(org.naviqore.service.TimeType.DEPARTURE), eq(org.naviqore.service.StopScope.CHILDREN),
                    eq(org.naviqore.service.RealtimeMode.REALTIME));
        }

        @Test
        void shouldSucceedWithExplicitTimesAndLimit() throws org.naviqore.service.exception.StopNotFoundException {
            String stopId = "stopId";
            int limit = 1;
            OffsetDateTime fromTime = OffsetDateTime.now();
            OffsetDateTime untilTime = fromTime.plusMinutes(30);

            org.naviqore.service.Stop serviceStop = mock(org.naviqore.service.Stop.class);
            when(scheduleInformationService.getStopById(stopId)).thenReturn(serviceStop);
            org.naviqore.service.StopTime st1 = mock(org.naviqore.service.StopTime.class);
            org.naviqore.service.StopTime st2 = mock(org.naviqore.service.StopTime.class);
            org.naviqore.service.Trip trip1 = mock(org.naviqore.service.Trip.class, RETURNS_DEEP_STUBS);
            when(trip1.getRoute().getTravelMode()).thenReturn(FakePublicTransitService.BUS);
            when(st1.getStop()).thenReturn(serviceStop);
            when(st1.getTrip()).thenReturn(trip1);
            when(scheduleInformationService.getStopTimes(any(), any(), any(), any(), any(), any())).thenReturn(
                    List.of(st1, st2));

            List<StopEvent> result = scheduleController.getStopTimes(stopId, fromTime, untilTime, TimeType.ARRIVAL,
                    StopScope.CHILDREN, RealtimeMode.SCHEDULED, limit);

            assertEquals(1, result.size());
            verify(scheduleInformationService).getStopTimes(eq(serviceStop), eq(fromTime), eq(untilTime),
                    eq(org.naviqore.service.TimeType.ARRIVAL), eq(org.naviqore.service.StopScope.CHILDREN),
                    eq(org.naviqore.service.RealtimeMode.SCHEDULED));
        }

        @Test
        void shouldGiveExpectedAndPlannedTimes() throws org.naviqore.service.exception.StopNotFoundException {
            String stopId = "stopId";
            OffsetDateTime fromTime = OffsetDateTime.now();
            OffsetDateTime expectedTime = fromTime.plusMinutes(3);

            org.naviqore.service.Stop serviceStop = mock(org.naviqore.service.Stop.class);
            when(scheduleInformationService.getStopById(stopId)).thenReturn(serviceStop);
            org.naviqore.service.StopTime stopTime = mock(org.naviqore.service.StopTime.class);
            org.naviqore.service.Trip trip = mock(org.naviqore.service.Trip.class, RETURNS_DEEP_STUBS);
            when(trip.getRoute().getTravelMode()).thenReturn(FakePublicTransitService.BUS);
            when(stopTime.getStop()).thenReturn(serviceStop);
            when(stopTime.getTrip()).thenReturn(trip);
            when(stopTime.getDepartureTime()).thenReturn(fromTime);
            when(stopTime.getExpectedDepartureTime()).thenReturn(Optional.of(expectedTime));
            when(scheduleInformationService.getStopTimes(any(), any(), any(), any(), any(), any())).thenReturn(
                    List.of(stopTime));

            List<StopEvent> result = scheduleController.getStopTimes(stopId, fromTime, null, TimeType.DEPARTURE,
                    StopScope.CHILDREN, RealtimeMode.REALTIME, 10);

            StopTime departure = result.getFirst().getStopTime();
            assertEquals(fromTime, departure.getDepartureTime());
            assertEquals(expectedTime, departure.getExpectedDepartureTime());
            assertNull(departure.getExpectedArrivalTime());
        }

        @Test
        void shouldSucceedWithNullFromDateTime() throws org.naviqore.service.exception.StopNotFoundException {
            String stopId = "stopId";

            org.naviqore.service.Stop serviceStop = mock(org.naviqore.service.Stop.class);
            when(scheduleInformationService.getStopById(stopId)).thenReturn(serviceStop);
            when(scheduleInformationService.getStopTimes(any(), any(), any(), any(), any(), any())).thenReturn(
                    Collections.emptyList());

            scheduleController.getStopTimes(stopId, null, null, TimeType.DEPARTURE, StopScope.CHILDREN,
                    RealtimeMode.REALTIME, 10);

            verify(scheduleInformationService).getStopTimes(eq(serviceStop), any(OffsetDateTime.class),
                    any(OffsetDateTime.class), eq(org.naviqore.service.TimeType.DEPARTURE),
                    eq(org.naviqore.service.StopScope.CHILDREN), eq(org.naviqore.service.RealtimeMode.REALTIME));
        }

        @Test
        void shouldFailWithStopNotFoundException() throws org.naviqore.service.exception.StopNotFoundException {
            String stopId = "stopId";
            when(scheduleInformationService.getStopById(stopId)).thenThrow(
                    org.naviqore.service.exception.StopNotFoundException.class);

            StopNotFoundException exception = assertThrows(StopNotFoundException.class,
                    () -> scheduleController.getStopTimes(stopId, null, null, TimeType.DEPARTURE, StopScope.CHILDREN,
                            RealtimeMode.REALTIME, 10));

            assertEquals("Stop with ID 'stopId' not found.", exception.getMessage());
        }

        @Test
        void shouldFailWithUntilDateTimeBeforeFromDateTime() {
            String stopId = "stopId";
            OffsetDateTime from = OffsetDateTime.now();
            OffsetDateTime until = from.minusMinutes(1);

            InvalidParametersException exception = assertThrows(InvalidParametersException.class,
                    () -> scheduleController.getStopTimes(stopId, from, until, TimeType.DEPARTURE, StopScope.CHILDREN,
                            RealtimeMode.REALTIME, 10));
            assertEquals("Until date time must be after from date time.", exception.getMessage());
        }
    }
}