"""Offline model worker, data selection and sensor diagnostics guardrails."""
from pathlib import Path
import hashlib
import io
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from native import dk_engine_verify as engine
from tools.check_quest import xr_event


class DkEngineTest(unittest.TestCase):
    def test_body_progress_and_role_diagnostics(self):
        role='DK calibrated, slot roles='
        for slots,names in [('7/8','左脚、右脚'), ('8/7','右脚、左脚')]:
            self.assertIn(names,xr_event('QPH-Swift',role+slots))
        msg='DK body solved=43 unavailable=2 expired=1 busy=5 observations=41'
        self.assertIn('有效 43 帧',xr_event('QPH-Swift',msg))
        self.assertIn('互联读取待核对',xr_event('QPH-Swift',msg))
        for bad in (role+'7/7',role+'7/8 device',msg+' user',msg.replace('expired=1','expired=3'),
                    msg.replace('busy=5','busy=-1'),msg.replace('solved=43','solved=4294967295')):
            self.assertIsNone(xr_event('QPH-Swift',bad))
        self.assertIsNone(xr_event('QPH-Cal',msg))
        self.assertIn('普通窗口',xr_event('QPH-Cal','window_head_opened 0'))

    def test_input_status_does_not_claim_calibration(self):
        msg='DK input acceptedA=123 acceptedB=456 skipped=7'
        self.assertIn('A 123、B 456',xr_event('QPH-Swift',msg))
        self.assertIn('未验证校准',xr_event('QPH-Swift',msg))
        for bad in (msg+' private',msg.replace('123','-1'),msg.replace('123','1'*10)):
            self.assertIsNone(xr_event('QPH-Swift',bad))
        self.assertIsNone(xr_event('QphDk',msg))
        for label in ('ready','released','unavailable'):
            self.assertIsNotNone(xr_event('QPH-Swift','DK input '+label))
            self.assertIsNone(xr_event('QPH-Swift','DK input '+label+' private'))

    def test_three_second_buckets(self):
        msg = 'session=6 DK capture latency=0 windows=3 min3s=100 max3s=101 atMost100=2'
        summary = xr_event('QphDk', msg)
        self.assertIn('3 个完整 3 秒窗口', summary)
        self.assertIn('不超过 100 帧的窗口 2 个', summary)
        self.assertIn('未验证', summary)
        for bad in (msg+' secret',msg.replace('=3 min','=0 min'),msg.replace('=3 min','=1 min'),
                    msg.replace('=100 max','=102 max'),msg.replace('=100 max','=101 max'),
                    msg.replace('=101 at','=100 at'),msg[:-1]+'4',msg[:-1]+'0',msg[:-1]+'3'):
            self.assertIsNone(xr_event('QphDk',bad))
        self.assertIsNone(xr_event('QPH-Swift',msg))

    def test_sensor_input_needs_clean_disconnect_and_no_roles(self):
        log = (b'QPH_DK CPU_READY\n' + (b'QPH_DK CPU_LIST\nCreate snpe engine success!\n'
               b'Initialize done,\n') * 4 + b'QPH_DK INITIALIZED\n'
               b'QPH_DK INPUT 2000 RESET 1 REJECTED 1\nQPH_DK UNASSIGNED 24 EXECUTED 0\n'
               b'QPH_DK CAPTURE 30 99 100 101 STATIC_REJECTED\nQPH_DK REJECTED_WITH_DATA\n'
               b'QPH_DK DETACHED 2\nQPH_DK RELEASED\n')
        engine.check_sensors(0,log)
        for key in (b'2000',b'RESET 1',b'REJECTED 1',b'STATIC_REJECTED',b'REJECTED_WITH_DATA',b'UNASSIGNED 24',b'EXECUTED 0',
                    b'DETACHED 2',b'RELEASED',b'Initialize done,'):
            with self.assertRaises(ValueError):
                engine.check_sensors(0,log.replace(key,b'',1))
        with self.assertRaises(ValueError):
            engine.check_sensors(-11,log)

    def test_clock_queue_aggregates(self):
        msg = ('session=1 DK fit latency=7 fits=10 invalid=0 stalled=1 ahead=2 maxLagUs=5011 '
               'measured=9 delayed=3 maxQueueMs=12')
        event = xr_event('QphDk', msg)
        self.assertIn('档 7 回调时钟拟合 10 次', event)
        self.assertIn('最长 12 毫秒', event)
        for bad in [msg+' private', msg.replace('=7 fits', '=3 fits'), msg.replace('=10 invalid', '=8 invalid'),
                    msg.replace('=9 delayed', '=2 delayed'), msg.replace('=12', '=9'),
                    msg.replace('ahead=2', 'ahead=10'), msg.replace('stalled=1', 'stalled=11')]:
            self.assertIsNone(xr_event('QphDk', bad))
        self.assertIsNone(xr_event('QPH-Swift', msg))
        quiet = ('session=1 DK fit latency=0 fits=0 invalid=1 stalled=0 ahead=0 maxLagUs=0 '
                 'measured=0 delayed=0 maxQueueMs=0')
        self.assertIn('无排队时间读数', xr_event('QphDk', quiet))

    def test_inference_requires_completions(self):
        ready = b'QPH_DK CPU_LIST\nCreate snpe engine success!\nInitialize done,\n'
        log = b'QPH_DK CPU_READY\n'+ready*4+b'QPH_DK INITIALIZED\n'
        for mode in (0,1):
            if mode:
                log += ready
            log += b''.join(f'QPH_DK RESULT {mode} {i} 5.000000000000\n'.encode() for i in range(1,9))
        log += b'QPH_DK EXECUTED 16\nQPH_DK RELEASED\n'
        self.assertEqual(engine.check_inference(0, log), [5.]*16)
        for bad in (log+log, log.replace(b'EXECUTED 16', b'EXECUTED 15'), log.replace(b'RELEASED', b''),
                    log.replace(b'5.000000000000', b'nan'), log.replace(b'CPU_LIST', b'GPU_LIST', 1),
                    log.replace(b'1 2 5.', b'1 1 5.'), log.replace(b'5.', b'99999.', 1),
                    log.replace(b'Initialize done,', b'', 1)):
            with self.assertRaises(ValueError):
                engine.check_inference(0, bad)
        with self.assertRaises(ValueError):
            engine.check_inference(-11, log)

    def test_inference_requires_repeat_and_input_response(self):
        fixed = [1.]*16
        variation = ([1.]*4+[2.]*4)*2
        engine.compare_inference(fixed, fixed, variation)
        for repeat, changed in [(variation, variation), (fixed, fixed), (fixed, variation[:-1]),
                                (fixed, [2.]+variation[1:]), (fixed, variation[:8]+fixed[:8])]:
            with self.assertRaises(ValueError):
                engine.compare_inference(fixed, repeat, changed)

    def test_initialization_is_a_separate_check(self):
        log = (b'QPH_DK CPU_READY\n' + (b'QPH_DK CPU_LIST\nCreate snpe engine success!\n'
               b'Initialize done,\n') * 4 + b'QPH_DK INITIALIZED\nQPH_DK RELEASED\n')
        engine.check_result(0, log)
        for status, data in [(10, log), (-11, log), (0, log.replace(b'CPU_LIST', b'GPU_LIST', 1)),
                             (0, log.replace(b'Initialize done,', b'', 1)), (0, log.split(b'QPH_DK RELEASED')[0]),
                             (0, log.replace(b'QPH_DK INITIALIZED', b'')), (0, log+log)]:
            with self.assertRaises(ValueError):
                engine.check_result(status, data)

    def test_dk_only_manifest(self):
        raw = engine.NEO.read_text()
        files = engine.manifest(raw)
        self.assertEqual(len(files),13)
        self.assertEqual(len(engine.assets()),13)
        self.assertNotIn('libs/'+engine.SERVICE,engine.assets())
        for altered in (raw.replace('/s1/', '/s2/'),raw.replace('/s1/', '/../'),
                        raw+raw,raw.replace('gflags', 'other'),raw.split('\n',1)[1],
                        raw.replace('snpe_inferencer.json.cpt','wrong.cpt')):
            with self.assertRaises(ValueError):
                engine.manifest(altered)

    def test_reuse_only_verified_files(self):
        data=b'test-only'
        digest=hashlib.sha256(data).hexdigest()
        for variant in (data,b'wrong',None):
            archive=io.BytesIO()
            with ZipFile(archive,'w') as z:
                z.writestr('dk-test/dk-engine-test',b'not trusted')
                z.writestr('dk-test/../../unexpected',b'not selected')
                if variant is not None:
                    z.writestr('dk-test/libs/fixture',variant)
            with tempfile.TemporaryDirectory() as tmp, patch.object(engine,'assets',return_value={'libs/fixture':digest}):
                work=Path(tmp)
                if variant==data:
                    self.assertEqual(engine.unpack_assets(archive,work),{work/'libs/fixture':digest})
                    self.assertEqual((work/'libs/fixture').read_bytes(),data)
                else:
                    with self.assertRaises(ValueError):
                        engine.unpack_assets(archive,work)
                self.assertFalse((work/'dk-engine-test').exists())

    def test_reuse_one_complete_data_tree(self):
        data=b'test-only'
        digest=hashlib.sha256(data).hexdigest()
        for roots in [(engine.RUNTIME,),(engine.KIT,engine.RUNTIME)]:
            archive=io.BytesIO()
            with ZipFile(archive,'w') as z:
                for root in roots:z.writestr(root+'libs/fixture',data)
            with tempfile.TemporaryDirectory() as tmp, patch.object(engine,'assets',return_value={'libs/fixture':digest}):
                if len(roots)==1:
                    result=engine.unpack_assets(archive,Path(tmp))
                    self.assertEqual(result,{Path(tmp)/'libs/fixture':digest})
                else:
                    with self.assertRaises(ValueError):engine.unpack_assets(archive,Path(tmp))

    def test_only_aggregates(self):
        msg=('session=9 DK spacing latency=0 steps=50 sensorUs=12500 deliveryUs=13000 '
             'maxDeliveryUs=87000 burst=2 skipped=1')
        result=xr_event('QphDk',msg)
        for text in ('会话 9 档 0','50 次','设备均值 12500','到达均值 13000','最长 87000','密集到达 2','跳过 1'):
            self.assertIn(text,result)
        for invalid in (msg+' detail',msg.replace('=0 steps','=99 steps'),msg.replace('burst=2','burst=51'),
                        msg.replace('steps=50','steps=0'),msg.replace('87000','12000'),
                        msg.replace('12500','9'),msg.replace('87000','1000001')):
            self.assertIsNone(xr_event('QphDk',invalid))
        empty=('session=9 DK spacing latency=7 steps=0 sensorUs=0 deliveryUs=0 '
               'maxDeliveryUs=0 burst=0 skipped=1')
        self.assertIn('暂无连续帧间隔',xr_event('QphDk',empty))
        self.assertIsNone(xr_event('QPH-Swift',msg))
        self.assertIsNone(xr_event('QPH-Swift','DK factory block finite private'))
        self.assertIn('未验证佩戴校准',xr_event('QPH-Swift','DK factory block finite'))
        self.assertIn('异常',xr_event('QPH-Swift','DK factory block unusable'))


if __name__=='__main__':
    unittest.main()
