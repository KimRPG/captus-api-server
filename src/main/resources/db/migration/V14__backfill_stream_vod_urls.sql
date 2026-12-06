update streams stream
set vod_url =
    case channel.platform
        when 'CHZZK' then 'https://chzzk.naver.com/video/' || stream.platform_stream_id
        when 'SOOP' then 'https://vod.sooplive.com/player/' || stream.platform_stream_id
    end
from channels channel
where channel.id = stream.channel_id
  and stream.vod_url is null
  and exists (
      select 1
      from chat_analysis_jobs analysis_job
      where analysis_job.stream_id = stream.id
        and analysis_job.source = 'VOD'
  );
