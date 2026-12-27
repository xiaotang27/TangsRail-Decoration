package top.xiaotang27.trdm.control;

import mtr.data.Station;
import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.Map;

/** 纯函数车站范围判定，客户端与服务端通用，不依赖 Level。 */
public final class StationScope {

    private StationScope() {
    }

    /** 坐标所属车站，不在站内返回 null。 */
    public static Station stationAt(Collection<Station> stations, BlockPos pos) {
        for (final Station station : stations) {
            if (station.inArea(pos.getX(), pos.getZ())) {
                return station;
            }
        }
        return null;
    }

    public static Station stationOf(Map<Long, Station> platformIdToStation, long platformId) {
        return platformIdToStation.get(platformId);
    }

    /** 两站是否相同，null 不算。 */
    public static boolean sameStation(Station left, Station right) {
        return left != null && right != null && left.id == right.id;
    }
}
