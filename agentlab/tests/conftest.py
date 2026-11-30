import pytest
from agentlab import erp
from agentlab.tools import Toolbox

@pytest.fixture
def env():
    con = erp.init(erp.connect())
    inbox = []
    t = [1000.0]
    box = Toolbox(con, inbox=inbox, clock=lambda: t[0])
    return con, box, inbox, t
