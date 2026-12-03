#!/bin/sh
# 输入仅为脱敏浏览器结果与只读时间线；时间精度受约1秒的观察采样影响。
set -eu
out=${1:?evidence directory required}
jq -s --slurpfile events "$out/events.jsonl" --slurpfile probe "$out/browser.json" '
  ($events[] | select(.event=="stop_requested") | .time) as $stop |
  ($probe[0].rows | sort_by(.start)) as $r |
  ($r | map(select(.status!=200 or .error!=null or .id!=$probe[0].expectedId))) as $bad |
  ([.[]|select(.kind=="endpoints" and .observed<$stop)] | last | .endpoints[] | select(.nodeName=="tiny-worker-01") | .addresses[0]) as $ip |
  {
    stoppedAt:$stop, workerPodIP:$ip, requests:($r|length),
    failures:($bad|length), statusCounts:($r|group_by(.status)|map({status:.[0].status,count:length})),
    maxMs:($r|map(.ms)|max), errors:($bad|map({start,end,status,error,ms})),
    nodeNotReady:([.[]|select(.kind=="node" and .observed>=$stop and any(.ready[]; .status!="True"))|.observed]|min),
    endpointRemoved:([.[]|select(.kind=="endpoints" and .observed>=$stop and (any(.endpoints[]; .nodeName=="tiny-worker-01" and .conditions.ready==true)|not))|.observed]|min),
    envoyHealthFailure:([.[]|select(.kind=="envoy" and .observed>=$stop and any(.clusters[].host_statuses[]?; .address.socket_address.address==$ip and (.health_status.failed_active_health_check==true or .health_status.failed_outlier_check==true)))|.observed]|min),
    envoyActiveFailure:([.[]|select(.kind=="envoy" and .observed>=$stop and any(.clusters[].host_statuses[]?; .address.socket_address.address==$ip and .health_status.failed_active_health_check==true))|.observed]|min),
    envoyOutlierFailure:([.[]|select(.kind=="envoy" and .observed>=$stop and any(.clusters[].host_statuses[]?; .address.socket_address.address==$ip and .health_status.failed_outlier_check==true))|.observed]|min),
    envoyEDSDraining:([.[]|select(.kind=="envoy" and .observed>=$stop and any(.clusters[].host_statuses[]?; .address.socket_address.address==$ip and .health_status.eds_health_status=="DRAINING"))|.observed]|min),
    envoyEndpointRemoved:([.[]|select(.kind=="envoy" and .observed>=$stop and (any(.clusters[].host_statuses[]?; .address.socket_address.address==$ip)|not))|.observed]|min),
    firstSuccessAfterLastFailure:(if ($bad|length)>0 then ([$r[]|select(.start>=($bad|map(.end)|max) and .status==200 and .error==null)]|first) else null end)
  }' "$out/timeline.jsonl"
