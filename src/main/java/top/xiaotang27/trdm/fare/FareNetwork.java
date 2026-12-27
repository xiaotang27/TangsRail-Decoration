package top.xiaotang27.trdm.fare;

import java.util.List;

/** 计费图输入：车站快照与各线路车站序列；客户端由 ClientFareNetwork 从 MTR 数据生成，单测用假数据。 */
public interface FareNetwork {

    List<FareStation> stations();

    List<FareRoute> routes();
}
