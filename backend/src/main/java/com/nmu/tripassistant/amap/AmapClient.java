package com.nmu.tripassistant.amap;

import com.nmu.tripassistant.agent.dto.PoiCandidate;
import com.nmu.tripassistant.agent.dto.WeatherDay;

import java.util.List;

public interface AmapClient {

    List<PoiCandidate> searchPoi(String city, String keyword, String type);

    List<WeatherDay> weather(String city, int days);

    RouteResult direction(double originLng, double originLat, double destLng, double destLat);

    record RouteResult(int durationSec, int distanceMeter, String polyline, String strategy) {
    }
}
