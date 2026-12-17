"""Offline smoke tests for the JDK exporter and its interactive HTML. Run with a local Chromium executable."""
from pathlib import Path
import json
import subprocess
import sys
import tempfile
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent
FIXTURE = r'''
import java.nio.file.*;
import jdk.jfr.*;
class Fixture {
    @Name("com.atomlib.PagePhase") @StackTrace(false)
    static class Phase extends Event {
        String host = "</script><script>window.injected=1</script>", page="demo",phase="draw";
        int hostIdentity=1,pageIdentity=9;
        long layoutNanos,buildNanos,dynamicNanos,regionNanos;
        int dynamicCalls=2,regionCalls,cacheDraws=1,replays,directDraws;
        boolean success=true;
    }
    public static void main(String[] args) throws Exception {
        try (var r=new Recording()) {
            r.enable(Phase.class);
            r.start();
            if (args.length>1) {
                for(int i=0;i<24;i++) {
                    var e=new Phase();
                    e.hostIdentity=i%2+1;
                    e.success=i!=3;
                    e.begin();
                    Thread.sleep(1);
                    e.dynamicNanos=500000;
                    e.commit();
                }
            }
            r.stop();r.dump(Path.of(args[0]));
        }
    }
}
'''

def verify(browser):
    with tempfile.TemporaryDirectory() as name:
        d=Path(name)
        fixture=d/'Fixture.java'
        fixture.write_text(FIXTURE)
        file=d/'capture.jfr'
        out=d/'panel.html'
        for populated in [False,True]:
            subprocess.run(['java',str(fixture),str(file)]+(['events'] if populated else []),check=True)
            cmd=['java',str(ROOT/'RenderPanel.java'),str(file),str(out),'en']
            result=subprocess.run(cmd,capture_output=True)
            assert (result.returncode==0)==populated, result.stderr
            assert out.exists()==populated
            if not populated:
                assert b'No AtomLib events' in result.stderr
        content=out.read_bytes()
        assert subprocess.run(cmd,capture_output=True).returncode!=0 and content==out.read_bytes()
        page=browser.new_page(viewport={'width':1200,'height':900})
        errors=[]
        page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto(out.as_uri())
        assert page.evaluate('!window.injected')
        assert len(json.loads(page.locator('#source').text_content())['rows'])==24
        assert page.locator('#host option').count()==2
        assert page.locator('#tiles .value').nth(2).text_content().strip()=='24'
        for i in (0,1):
            page.locator('#host').select_option(index=i)
            ident=page.locator('#host').evaluate('e=>JSON.parse(e.value)[1]')
            assert page.locator('#tiles .value').last.text_content().strip()==('1' if ident=='2' else '0')
        # Verify the inclusive stage split against the recorded numbers, not just the event counts.
        rows=json.loads(page.locator('#source').text_content())['rows']
        chosen=[r for r in rows if r[3]==ident]
        total=sum(r[4] for r in chosen)
        layout=sum(r[9] for r in chosen)
        host=sum(sum(r[10:13]) for r in chosen)
        assert host==6000000
        displayed=page.locator('#cost .line b').all_text_contents()
        for label,ns in zip(displayed,[host,layout,total-layout-host],strict=True):
            assert abs(float(label.split()[0])*1e6-ns)<=501,(label,ns)
        assert 'Unassigned' in page.locator('#timings').text_content()
        assert page.locator('#timings tbody td').last.text_content()==displayed[-1].split()[0]
        assert 'Older events' in page.locator('#notice').text_content()
        # Exercise the enhanced schema with real JFR serialization. The old exporter
        # must not silently bury the extra 0.25 ms per event in the remainder.
        newer=d/'detailed.html'
        fixture.write_text(FIXTURE.replace('long layoutNanos', '''
        long cacheNanos=50000,rasterNanos=75000,borrowNanos=25000,compositeNanos=100000;
        long layoutNanos'''))
        subprocess.run(['java',str(fixture),str(file),'events'],check=True)
        subprocess.run(['java',str(ROOT/'RenderPanel.java'),str(file),str(newer),'en'],check=True)
        page.goto(newer.as_uri())
        details=json.loads(page.locator('#source').text_content())['rows']
        assert all(r[18:]==[50000,75000,25000,100000] for r in details)
        ident=page.locator('#host').evaluate('e=>JSON.parse(e.value)[1]')
        total=sum(r[4] for r in details if r[3]==ident)
        assert page.locator('#notice').text_content()==''
        actual=page.locator('#cost .line b').all_text_contents()
        for label,ns in zip(actual,[6000000,0,600000,900000,300000,1200000,total-9000000],strict=True):
            assert abs(float(label.split()[0])*1e6-ns)<=501,(label,ns)
        assert page.locator('#timings tbody td').all_text_contents()[1:]==[x.split()[0] for x in actual]
        assert 'Texture borrowing' in page.locator('#legend').text_content()
        page.goto(out.as_uri())
        box=page.locator('#canvas').bounding_box()
        page.mouse.move(box['x']+60,box['y']+80)
        page.mouse.down()
        page.mouse.move(box['x']+box['width']*.5,box['y']+80,steps=8)
        page.mouse.up()
        count=int(page.locator('#tiles .value').nth(2).text_content().strip())
        assert 0<count<24
        page.locator('#reset').click()
        page.locator('#peak').click()
        assert not page.locator('#reset').is_disabled()
        page.locator('#language').click()
        assert page.locator('#title').text_content()=='渲染性能'
        page.set_viewport_size({'width':375,'height':812})
        assert page.evaluate('document.documentElement.scrollWidth')<=375
        # Single-sample host and a later zero-length bridge event in a different tab.
        data=json.loads(page.locator('#source').text_content())
        r=data['rows'][0]
        r[4]=122808000
        data['rows']=[r,[r[0]+100,'G',r[2],r[3],0,'main',True,None,None,0,0,0,0,0,False,False]]
        import re
        raw=out.read_text(encoding='utf8')
        payload=json.dumps(data).replace('<',r'\u003c')
        single=d/'single.html'
        single.write_text(re.sub(r'(?s)(id="source">).*?(</script>)',lambda m:m[1]+payload+m[2],raw),encoding='utf8')
        page.goto(single.as_uri())
        assert '0.123 s' in page.locator('#scope').text_content()
        page.locator('#tabs button').nth(1).click()
        page.locator('#peak').click()
        assert page.locator('#tiles .value').last.text_content().strip()=='0'
        assert '1 pass' in page.locator('#scope').text_content()
        # The aggregate state value must be replaced by its four components in the detail table.
        data['rows'][1]=[r[0]+100,'G',r[2],r[3],36000000,'main',True,None,None,
                         10000000,5000000,6000000,7000000,1,True,False,1000000,2000000,3000000,4000000]
        payload=json.dumps(data).replace('<',r'\u003c')
        bridge=d/'bridge.html'
        bridge.write_text(re.sub(r'(?s)(id="source">).*?(</script>)',lambda m:m[1]+payload+m[2],raw),encoding='utf8')
        page.goto(bridge.as_uri())
        page.locator('#tabs button').nth(1).click()
        assert page.locator('#timings').text_content()==''
        cells=page.locator('#breakdown tbody td').all_text_contents()
        assert len(cells)==page.locator('#breakdown th').count()==12
        assert [float(x) for x in cells[4:11]]==[1,2,3,4,5,6,7]
        assert [float(x.split()[0]) for x in page.locator('#cost .line b').all_text_contents()]==[6,15,7,8]
        assert not errors,errors
        print('PASS empty, overwrite, escaped labels, host isolation, legacy and exclusive timings, failure, selection, peak, locale, mobile')

if __name__=='__main__':
    with sync_playwright() as p:
        browser=p.chromium.launch(executable_path=sys.argv[1])
        verify(browser)
        browser.close()
