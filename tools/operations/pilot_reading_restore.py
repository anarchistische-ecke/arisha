"""Find retained pilot readings independently of the FULL inventory mapping marker."""
import json

SQL = """
    SELECT json_build_object('deviceId',d.id,'externalId',d.external_device_id,
        'start',s.period_start,'end',s.period_end)
    FROM pilot_refresh_status f JOIN pilot_snapshot s ON s.version=f.current_snapshot_version
    JOIN vz_device_ref d ON d.installation_id=s.installation_id AND d.active
    WHERE f.id=1 AND s.installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1'
        AND EXISTS (SELECT 1 FROM pilot_reading r WHERE r.snapshot_version=s.version AND r.device_id=d.id)
    ORDER BY d.external_device_id,d.id LIMIT 1
    """


def retained_reading_config(sql):
    raw=sql(SQL)
    if not raw.strip():
        raise RuntimeError('No active device has readings in the retained pilot snapshot')
    value=json.loads(raw)
    if (not isinstance(value,dict) or set(value)!={'deviceId','externalId','start','end'}
            or type(value['externalId']) is not int or value['externalId']<=0
            or any(not isinstance(value[key],str) or not value[key] for key in ('deviceId','start','end'))):
        raise RuntimeError('Invalid retained pilot reading configuration')
    return value
